package org.chobit.ficwiki.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.model.Chapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 单章人物/关系抽取：分块 → 逐块调 Ollama → 本地取证 → 合并。
 *
 * <p><b>两段式</b>。第一段只让模型出人名，第二段只让模型在已确认人名之间判关系。
 * 让 20B 模型一次吐出「人名 + 逐字 quote + 关系」会把输出预算和注意力同时打满 ——
 * 实测结果是 60% 的块 JSON 截断，放开预算后又退化成无限重复补人名。
 *
 * <p><b>出处一律本地生成</b>。模型不写 quote，我方按字面在原文里检索该人名/该对人名
 * 所在的句子，检索不到就不收。这样「出处」这一环不存在幻觉空间，
 * 剩下来只有「人名是否真是人名」「关系类型判得对不对」需要人工过一遍。
 */
@Component
public class EntityExtractor {

    private static final Logger log = LoggerFactory.getLogger(EntityExtractor.class);

    private static final int DEFAULT_CHUNK_CHARS = 1800;
    private static final int OVERLAP_CHARS = 220;
    /** 人物出处的句子截断上限。 */
    private static final int MAX_QUOTE_CHARS = 80;
    /** 关系出处：包含双方人名的窗口上限。 */
    private static final int MAX_RELATION_QUOTE_CHARS = 160;
    /** 为了凑到一个完整句子，允许比上限多给的余量。 */
    private static final int BOUNDARY_SLACK = 20;
    /** 硬截断标记：告诉读者这一侧不是原句边界。 */
    private static final String ELLIPSIS = "…";
    /** 句末之后紧跟的收尾符号。 */
    private static final String CLOSERS = "”’」』）】";
    /**
     * 输出预算取下限 2000 —— 名字列表本身只要 ~200 token，但 gpt-oss 即便 {@code think=false}
     * 也会产出长度不定的推理段（实测 130~1600 字），预算卡到 600 会被推理吃光、正文返回空。
     * num_predict 是上限不是目标，调高不增加正常用例耗时。真实值由设置页的 num-predict 给。
     */
    private static final int MIN_NUM_PREDICT = 2000;
    /** 模型返回空内容时，按此倍数放大预算重试一次。 */
    private static final int BUDGET_RETRY_FACTOR = 3;

    private static final String NAMES_PROMPT = """
            你是中文武侠小说的人物名识别器。只做一件事：列出文本里出现的**人物名**。

            规则：
            1) 对白说话者、被称呼者、被旁白提及者、只出现一次的路人，全部要列；
            2) 只写人名本身，不写称谓后缀（姑娘/大人/掌门/公子/前辈/道长都不要）；
            3) 门派名、地名、招式名、兵器名、组织名、道号之外的称号，**不是人名，不要列**；
            4) 尊称/绰号单独出现时（如"那老者""师太"），只有确实指向某个具体人物才列；
            5) 每个人名只出现一次，不要列变体、不要列拼接形式、不要重复；
            6) 不确定是不是人名就不要列。
            """;

    private static final String RELATIONS_PROMPT = """
            你是中文武侠小说的人物关系判定器。只做一件事：在给定的人名之间判断关系。

            可用关系类型只有 8 种：
            血亲 / 师徒 / 同门 / 盟友 / 主仆 / 恋慕 / 敌对 / 宿敌

            规则：
            1) from 和 to 必须取自「已知人物」清单，禁止出现清单外的名字；
            2) 双方的相对关系必须能从这段原文直接读出，靠常识猜测的一律不写；
            3) 同一对人只给最贴切的一种关系；
            4) 关系看不出就不写，宁缺勿滥；relations 可以是空数组。
            """;

    private final OllamaClient client;
    private final ObjectMapper mapper = new ObjectMapper();

    public EntityExtractor(OllamaClient client) {
        this.client = client;
    }

    /**
     * 一次抽取的运行参数。全部来自设置页（{@code studio.yml} 覆盖层 + {@code application.yml} 默认值），
     * 不在代码里留硬编码 —— 否则页面改完不生效，配置界面就是摆设。
     */
    public record RunConfig(
            String baseUrl,
            String model,
            int numCtx,
            double temperature,
            int numPredict,
            String keepAlive,
            int timeoutSeconds,
            int chunkChars
    ) {

        public int budget() {
            return Math.max(MIN_NUM_PREDICT, numPredict);
        }

        public int chunk() {
            return chunkChars > 0 ? chunkChars : DEFAULT_CHUNK_CHARS;
        }
    }

    public record Character(String name, List<String> aliases, String quote) {
    }

    public record Relation(String from, String to, String kind, String quote) {
    }

    public record BlockStat(int index, int chars, boolean ok, String error,
                            long elapsedMs, int promptTokens, int evalTokens,
                            int rawCharacters, int droppedUnquoted) {
    }

    public record Extraction(
            String chapterId,
            String model,
            int chunkChars,
            List<BlockStat> blocks,
            List<Character> characters,
            List<Relation> relations,
            int rejected,
            long elapsedMs
    ) {
    }

    public Extraction extract(Chapter chapter, RunConfig cfg) {
        int target = cfg.chunk();
        List<String> chunks = chunk(bodyOf(chapter), target, OVERLAP_CHARS);

        Map<String, Character> byName = new LinkedHashMap<>();
        List<Relation> relations = new ArrayList<>();
        Set<String> relationKeys = new LinkedHashSet<>();
        List<BlockStat> stats = new ArrayList<>();
        String fullText = bodyOf(chapter);
        int rejected = 0;
        long totalElapsed = 0;

        // 第一段：人名。块内确认的人名按块留存，第二段只在这些名字之间判关系。
        List<Set<String>> chunkNames = new ArrayList<>();
        for (int i = 0; i < chunks.size(); i++) {
            String chunk = chunks.get(i);
            OllamaClient.ChatResult result = chatWithRetry(cfg, NAMES_PROMPT, chunk, ExtractionSchema.NAMES);
            totalElapsed += result.elapsedMs();

            Set<String> confirmed = new LinkedHashSet<>();
            chunkNames.add(confirmed);

            if (!result.ok()) {
                log.warn("{} 第 {} 块识名失败: {}", chapter.id(), i + 1, result.error());
                stats.add(new BlockStat(i + 1, chunk.length(), false, result.error(),
                        result.elapsedMs(), 0, 0, 0, 0));
                continue;
            }

            int raw = 0;
            int blockRejected = 0;
            try {
                for (JsonNode n : mapper.readTree(result.content()).path("names")) {
                    String name = dedupeName(n.asText("").strip());
                    if (name.isEmpty()) {
                        continue;
                    }
                    raw++;
                    // 硬门禁：名字必须在原文里逐字出现，否则就是模型编的。
                    if (!chunk.contains(name)) {
                        blockRejected++;
                        log.debug("{} 第 {} 块剔除不在原文的人名: {}", chapter.id(), i + 1, name);
                        continue;
                    }
                    if (name.length() > 8) {
                        blockRejected++;
                        continue;
                    }
                    String quote = evidence(fullText, name);
                    if (quote.isEmpty()) {
                        blockRejected++;
                        continue;
                    }
                    confirmed.add(name);
                    byName.merge(name, new Character(name, List.of(), quote), (old, neu) ->
                            new Character(old.name(), old.aliases(),
                                    old.quote().isEmpty() ? neu.quote() : old.quote()));
                }
            } catch (Exception e) {
                log.warn("{} 第 {} 块识名结果无法解析: {}", chapter.id(), i + 1, e.getMessage());
                stats.add(new BlockStat(i + 1, chunk.length(), false, "JSON 解析失败: " + e.getMessage(),
                        result.elapsedMs(), result.promptTokens(), result.evalTokens(), 0, 0));
                continue;
            }

            rejected += blockRejected;
            stats.add(new BlockStat(i + 1, chunk.length(), true, null,
                    result.elapsedMs(), result.promptTokens(), result.evalTokens(), raw, blockRejected));
        }

        // 第二段：关系。只在「本块已确认的人名」之间判，出处同样本地检索。
        for (int i = 0; i < chunks.size() && i < chunkNames.size(); i++) {
            Set<String> names = chunkNames.get(i);
            if (names.size() < 2) {
                continue;
            }
            String chunk = chunks.get(i);
            String user = "已知人物：" + String.join("、", names) + "\n\n原文：\n" + chunk;
            OllamaClient.ChatResult result = chatWithRetry(cfg, RELATIONS_PROMPT, user, ExtractionSchema.RELATIONS);
            totalElapsed += result.elapsedMs();

            if (!result.ok()) {
                log.warn("{} 第 {} 块判关系失败: {}", chapter.id(), i + 1, result.error());
                continue;
            }
            try {
                for (JsonNode r : mapper.readTree(result.content()).path("relations")) {
                    String from = r.path("from").asText("").strip();
                    String to = r.path("to").asText("").strip();
                    String kind = r.path("kind").asText("").strip();
                    if (from.isEmpty() || to.isEmpty() || from.equals(to)) {
                        continue;
                    }
                    if (!names.contains(from) || !names.contains(to)) {
                        rejected++;
                        continue;
                    }
                    if (!ExtractionSchema.RELATION_KINDS.contains(kind)) {
                        rejected++;
                        continue;
                    }
                    String quote = coOccurrence(chunk, from, to);
                    if (quote.isEmpty()) {
                        rejected++;
                        continue;
                    }
                    String key = from + "|" + to + "|" + kind;
                    if (relationKeys.add(key)) {
                        relations.add(new Relation(from, to, kind, quote));
                    }
                }
            } catch (Exception e) {
                log.warn("{} 第 {} 块关系结果无法解析: {}", chapter.id(), i + 1, e.getMessage());
            }
        }

        return new Extraction(
                chapter.id(),
                cfg.model(),
                target,
                List.copyOf(stats),
                List.copyOf(byName.values()),
                List.copyOf(relations),
                rejected,
                totalElapsed);
    }

    private static OllamaClient.ChatOptions options(RunConfig cfg, int budget) {
        return new OllamaClient.ChatOptions(
                cfg.model(),
                cfg.numCtx(),
                cfg.temperature(),
                budget,
                cfg.keepAlive(),
                cfg.timeoutSeconds());
    }

    /**
     * 空内容时放大预算重试一次。推理段长度不可预测，这是唯一能兜住的软失败
     * ——它既不是连接错误也不是格式错误，按章重跑代价太大，就地重试最划算。
     */
    private OllamaClient.ChatResult chatWithRetry(RunConfig cfg, String system, String user, JsonNode schema) {
        int budget = cfg.budget();
        OllamaClient.ChatResult first = client.chat(cfg.baseUrl(), options(cfg, budget), system, user, schema);
        if (first.ok() || !String.valueOf(first.error()).contains("空内容")) {
            return first;
        }
        log.info("模型返回空内容，预算 {} → {} 重试一次", budget, budget * BUDGET_RETRY_FACTOR);
        return client.chat(cfg.baseUrl(), options(cfg, budget * BUDGET_RETRY_FACTOR), system, user, schema);
    }

    private static String bodyOf(Chapter chapter) {
        return chapter.body() == null ? "" : chapter.body();
    }

    /**
     * 去掉模型爱加的修饰：书名号/引号/括号、句末标点。括号与标点会交替出现
     * （"《杜妆怜》。"），所以剥一轮不够，循环剥到稳定为止。
     */
    static String dedupeName(String raw) {
        String s = raw.strip();
        for (int i = 0; i < 3; i++) {
            String before = s;
            s = s.replaceAll("^[《〈“\"'\\[【(（]+", "");
            s = s.replaceAll("[》〉”\"'\\]】)）]+$", "");
            s = s.replaceAll("[，。、；：！？,.;:!?\\s]+$", "");
            s = s.strip();
            if (s.equals(before)) {
                break;
            }
        }
        return s;
    }

    /**
     * 人名出处：原文中第一次出现该名字所在的句子，超长则截断。
     */
    static String evidence(String text, String name) {
        int at = text.indexOf(name);
        if (at < 0) {
            return "";
        }
        return sentenceAround(text, at, at + name.length(), MAX_QUOTE_CHARS);
    }

    /**
     * 关系出处：双方人名必须落在**同一段落**且相距不超过 {@value #MAX_RELATION_QUOTE_CHARS} 字，
     * 然后取覆盖两者的那句话。
     *
     * <p>为什么卡同一段落：隔着段落的两句凑在一起只是字面共现，读不出关系；
     * 而中文长句常把关系拆成两截（"掌门人……便收了任宜紫……做嫡传弟子"），
     * 按"同一句"卡又会误杀。同段 + 有距离上限是这两者之间的分界线。
     */
    static String coOccurrence(String text, String a, String b) {
        for (String para : text.split("\n\\s*\n")) {
            if (!para.contains(a) || !para.contains(b)) {
                continue;
            }
            int bestStart = -1;
            int bestEnd = -1;
            int bestWidth = Integer.MAX_VALUE;
            int ia = para.indexOf(a);
            while (ia >= 0) {
                int ib = para.indexOf(b);
                while (ib >= 0) {
                    int s = Math.min(ia, ib);
                    int e = Math.max(ia + a.length(), ib + b.length());
                    if (e - s <= MAX_RELATION_QUOTE_CHARS && e - s < bestWidth) {
                        bestWidth = e - s;
                        bestStart = s;
                        bestEnd = e;
                    }
                    ib = para.indexOf(b, ib + 1);
                }
                ia = para.indexOf(a, ia + 1);
            }
            if (bestStart >= 0) {
                return sentenceAround(para, bestStart, bestEnd, MAX_RELATION_QUOTE_CHARS);
            }
        }
        return "";
    }

    /**
     * 取 [from, to) 附近的一句，长度不超过 maxChars。
     *
     * <p>为什么要对齐标点：机器截断出来的半句（「的少女叹了口气……」）读不出上下文，
     * 人也就没法核对，出处就白留了。宁可多给 20 字换一个完整的句子；实在整句超长，
     * 才硬截并在被切的一侧打省略号 —— 省略号是给读者的信号：这里不是原句边界。
     */
    private static String sentenceAround(String text, int from, int to, int maxChars) {
        int backLimit = Math.max(0, from - maxChars / 2);
        int start = from;
        while (start > backLimit && !isBoundary(text.charAt(start - 1))) {
            start--;
        }
        boolean headCut = start > 0 && !isBoundary(text.charAt(start - 1));

        int hardEnd = Math.min(text.length(), start + maxChars + BOUNDARY_SLACK);
        int end = Math.min(to, hardEnd);
        while (end < hardEnd && !isBoundary(text.charAt(end))) {
            end++;
        }
        boolean tailCut = end < text.length() && !isBoundary(text.charAt(end));
        if (tailCut) {
            end = Math.max(to, Math.min(hardEnd, start + maxChars));
        } else if (end < text.length() && text.charAt(end) != '\n') {
            end++;  // 把句末标点一起带走，别让引文看着像被吃掉结尾
            while (end < text.length() && CLOSERS.indexOf(text.charAt(end)) >= 0) {
                end++;  // 收尾的引号/括号属于上一句，跟着走
            }
        }

        String body = text.substring(start, end).strip();
        return (headCut ? ELLIPSIS : "") + body + (tailCut ? ELLIPSIS : "");
    }

    private static boolean isBoundary(char c) {
        return c == '。' || c == '！' || c == '？' || c == '\n' || c == '；' || c == '…';
    }

    /**
     * 按段落聚合分块，块尾带少量重叠，避免跨块的人名/关系被切断。
     */
    static List<String> chunk(String body, int target, int overlap) {
        String[] paragraphs = body.split("\n\\s*\n");
        List<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (String para : paragraphs) {
            String p = para.strip();
            if (p.isEmpty()) {
                continue;
            }
            if (current.length() > 0 && current.length() + p.length() + 1 > target) {
                chunks.add(current.toString().strip());
                String tail = tailOf(current.toString(), overlap);
                current = new StringBuilder();
                if (!tail.isBlank()) {
                    current.append(tail).append("\n\n");
                }
            }
            current.append(p).append("\n\n");
        }
        if (!current.isEmpty()) {
            String last = current.toString().strip();
            if (!last.isBlank()) {
                chunks.add(last);
            }
        }
        if (chunks.isEmpty() && !body.isBlank()) {
            chunks.add(body.strip());
        }
        return chunks;
    }

    private static String tailOf(String text, int maxChars) {
        String t = text.strip();
        if (t.length() <= maxChars) {
            return "";
        }
        int cut = t.length() - maxChars;
        int newline = t.indexOf('\n', cut);
        return newline > 0 ? t.substring(newline + 1).strip() : t.substring(cut).strip();
    }
}
