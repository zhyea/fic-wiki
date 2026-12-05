package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.ai.LocalResultStore;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.util.Slug;
import org.chobit.ficwiki.workbench.WorkbenchMemory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 抽取结果 + 人工判定 → 词条草稿（不落盘，纯计算）。
 *
 * <p>合并规则：
 * <ol>
 *   <li><b>人工判定优先</b>：drop 的名字整条丢弃；alias 的名字并进本体，章数取并集；</li>
 *   <li><b>达标才建词条</b>：出现章节数 ≥ 门槛（默认 2）才建；人工标了 keep 的可以越线，
 *       这是"人比机器有最终决定权"的落点；</li>
 *   <li><b>关系只写在 from 一侧</b>：ego 图已经能按 target 反查，双向各写一遍只会制造不一致；</li>
 *   <li><b>关系两端都得有词条</b>：写向一个不存在的 id 就是悬空双链，宁可计数后跳过；</li>
 *   <li><b>id 优先复用已有词条</b>：靠 title 反查，保证多次 merge 后 URL 不变。</li>
 * </ol>
 */
public final class EntryDraftBuilder {

    /** 关系写入时要求两端都有词条，否则跳过并计数。 */
    public enum RelationSkip {
        REJECTED, DROPPED, TARGET_MISSING
    }

    /**
     * 对称关系：A 是 B 的血亲，等价于 B 是 A 的血亲。
     *
     * <p>模型常把同一对关系正反各写一遍（实测 c0001 的「阿姊↔小黄缨 血亲」出了两条），
     * 不折叠就会在两个人的词条里各留一条重复证据。师徒/主仆有方向，不能折叠。
     */
    private static final Set<String> SYMMETRIC = Set.of(
            "血亲", "同门", "盟友", "恋慕", "敌对", "宿敌");

    public record DraftRelation(String target, String kind, List<String> sourceRefs, String quote) {
    }

    public record EntryDraft(
            String id,
            String title,
            List<String> aliases,
            String firstAppear,
            List<String> chapterIds,
            String introQuote,
            List<DraftRelation> relations,
            String model,
            String modelDigest,
            boolean reviewed
    ) {
        public int chapterCount() {
            return chapterIds.size();
        }
    }

    public record Result(
            List<EntryDraft> drafts,
            List<String> belowThreshold,
            Map<RelationSkip, Integer> relationSkips
    ) {
    }

    private EntryDraftBuilder() {
    }

    /**
     * @param chapters       全部章节（按 order 升序更佳，用于定首次出现）
     * @param extractions    抽取结果
     * @param memory         人工判定
     * @param existingByTitle 已有词条 title → id，用于 id 稳定
     * @param minChapters    建词条的最小出现章数
     */
    public static Result build(List<Chapter> chapters,
                               List<LocalResultStore.StoredExtraction> extractions,
                               WorkbenchMemory memory,
                               Map<String, String> existingByTitle,
                               int minChapters) {
        Map<String, LocalResultStore.StoredExtraction> byChapter = new LinkedHashMap<>();
        for (LocalResultStore.StoredExtraction e : extractions) {
            byChapter.put(e.chapterId(), e);
        }

        Map<String, Group> groups = new LinkedHashMap<>();
        Map<String, RelStat> relationStats = new LinkedHashMap<>();

        // 按 order 排序取首次出现：全书的折号有跳号，order 才是可靠次序
        List<Chapter> ordered = new ArrayList<>(chapters);
        ordered.sort(Comparator.comparingInt(Chapter::order));

        for (Chapter chapter : ordered) {
            LocalResultStore.StoredExtraction e = byChapter.get(chapter.id());
            if (e == null) {
                continue;
            }
            for (LocalResultStore.StoredCharacter sc : e.characters()) {
                String raw = sc.name() == null ? "" : sc.name().strip();
                if (raw.isEmpty() || memory.isDropped(raw)) {
                    continue;
                }
                String canonical = memory.resolveName(raw);
                if (memory.isDropped(canonical)) {
                    continue;
                }
                Group g = groups.computeIfAbsent(canonical, Group::new);
                if (!canonical.equals(raw)) {
                    g.aliases.add(raw);
                }
                g.chapterIds.add(chapter.id());
                if (g.firstAppear.isEmpty()) {
                    g.firstAppear = chapter.id();
                }
                if (g.quote.isEmpty() && sc.quote() != null && !sc.quote().isBlank()) {
                    g.quote = sc.quote();
                }
                if (g.model.isEmpty()) {
                    g.model = e.model();
                    g.modelDigest = e.modelDigest();
                }
            }
            for (LocalResultStore.StoredRelation sr : e.relations()) {
                String key = sr.from() + "|" + sr.to() + "|" + sr.kind();
                RelStat stat = relationStats.computeIfAbsent(key,
                        k -> new RelStat(sr.from(), sr.to(), sr.kind(), sr.quote()));
                stat.chapterIds.add(chapter.id());
            }
        }

        // 达标筛选
        List<Group> targets = new ArrayList<>();
        List<String> belowThreshold = new ArrayList<>();
        for (Group g : groups.values()) {
            boolean forced = isKept(g.name, memory);
            if (g.chapterIds.size() >= Math.max(1, minChapters) || forced) {
                targets.add(g);
            } else {
                belowThreshold.add(g.name);
            }
        }
        targets.sort(Comparator.comparingInt((Group g) -> g.chapterIds.size()).reversed()
                .thenComparing(g -> g.name));

        // id 指派：已有词条沿用，新建的避开占用
        Set<String> usedIds = new LinkedHashSet<>(existingByTitle.values());
        Map<String, String> idOf = new LinkedHashMap<>();
        for (Group g : targets) {
            String existing = existingByTitle.get(g.name);
            if (existing != null && !existing.isBlank()) {
                idOf.put(g.name, existing);
                continue;
            }
            String id = null;
            for (int n = 1; n <= 50; n++) {
                String candidate = Slug.withPrefix("char", g.name, n);
                if (!usedIds.contains(candidate)) {
                    id = candidate;
                    usedIds.add(candidate);
                    break;
                }
            }
            if (id != null) {
                idOf.put(g.name, id);
            }
        }

        // 关系落到 from 一侧，两端都要有词条
        for (Group g : targets) {
            g.relations.clear();
        }
        Map<RelationSkip, Integer> skips = new LinkedHashMap<>();
        for (RelStat stat : relationStats.values()) {
            String from = memory.resolveName(stat.from);
            String to = memory.resolveName(stat.to);
            if (memory.isDropped(from) || memory.isDropped(to)) {
                skips.merge(RelationSkip.DROPPED, 1, Integer::sum);
                continue;
            }
            // 否决是按人看到的那条三元组记的，正反两种键都要查
            if (memory.isRejected(from + "|" + to + "|" + stat.kind)
                    || memory.isRejected(stat.from + "|" + stat.to + "|" + stat.kind)
                    || memory.isRejected(to + "|" + from + "|" + stat.kind)) {
                skips.merge(RelationSkip.REJECTED, 1, Integer::sum);
                continue;
            }
            // 对称关系收敛到字典序在前的一侧，免得正反各留一条
            if (SYMMETRIC.contains(stat.kind) && from.compareTo(to) > 0) {
                String swap = from;
                from = to;
                to = swap;
            }
            Group fromGroup = findGroup(targets, from);
            Group toGroup = findGroup(targets, to);
            if (fromGroup == null || toGroup == null) {
                skips.merge(RelationSkip.TARGET_MISSING, 1, Integer::sum);
                continue;
            }
            mergeRelation(fromGroup, new DraftRelation(
                    idOf.get(to), stat.kind, new ArrayList<>(stat.chapterIds), stat.quote));
        }

        List<EntryDraft> drafts = new ArrayList<>(targets.size());
        for (Group g : targets) {
            String id = idOf.get(g.name);
            if (id == null) {
                continue;
            }
            boolean reviewed = isKept(g.name, memory) || memory.person(g.name) != null;
            drafts.add(new EntryDraft(id, g.name, new ArrayList<>(g.aliases), g.firstAppear,
                    new ArrayList<>(g.chapterIds), g.quote, new ArrayList<>(g.relations),
                    g.model, g.modelDigest, reviewed));
        }
        return new Result(drafts, belowThreshold, skips);
    }

    private static boolean isKept(String name, WorkbenchMemory memory) {
        WorkbenchMemory.PersonDecision d = memory.person(name);
        return d != null && WorkbenchMemory.KEEP.equals(d.decision());
    }

    /** 同一 (target, kind) 只留一条，章节取自并集 —— 对称关系折叠后可能撞上同一条。 */
    private static void mergeRelation(Group group, DraftRelation incoming) {
        for (int i = 0; i < group.relations.size(); i++) {
            DraftRelation existing = group.relations.get(i);
            if (existing.target().equals(incoming.target()) && existing.kind().equals(incoming.kind())) {
                Set<String> refs = new LinkedHashSet<>(existing.sourceRefs());
                refs.addAll(incoming.sourceRefs());
                group.relations.set(i, new DraftRelation(existing.target(), existing.kind(),
                        new ArrayList<>(refs), existing.quote()));
                return;
            }
        }
        group.relations.add(incoming);
    }

    private static Group findGroup(List<Group> groups, String name) {
        for (Group g : groups) {
            if (g.name.equals(name)) {
                return g;
            }
        }
        return null;
    }

    private static final class Group {
        private final String name;
        private final Set<String> aliases = new LinkedHashSet<>();
        private final Set<String> chapterIds = new LinkedHashSet<>();
        private final List<DraftRelation> relations = new ArrayList<>();
        private String quote = "";
        private String firstAppear = "";
        private String model = "";
        private String modelDigest = "";

        private Group(String name) {
            this.name = name;
        }
    }

    private static final class RelStat {
        private final String from;
        private final String to;
        private final String kind;
        private final String quote;
        private final Set<String> chapterIds = new LinkedHashSet<>();

        private RelStat(String from, String to, String kind, String quote) {
            this.from = from;
            this.to = to;
            this.kind = kind;
            this.quote = quote == null ? "" : quote;
        }
    }
}
