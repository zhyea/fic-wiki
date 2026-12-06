package org.chobit.ficwiki.workbench;

import org.chobit.ficwiki.ai.LocalResultStore;
import org.chobit.ficwiki.book.BookEnv;
import org.chobit.ficwiki.content.ChapterLoader;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.settings.ModelSettings;
import org.chobit.ficwiki.settings.StudioSettingsStore;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 工作台数据聚合：章节 + 抽取结果 + 人工记忆 → 视图数据。
 *
 * <p>记忆在这一层就参与运算，而不是留给页面「看起来像」：
 * 被判为 drop 的人名默认不出现（但保留在列表里，否则忽略之后无法撤销），
 * 被判为 alias 的人名并进本体、章数累加，被判为 reject 的关系默认不显示。
 * 页面上看到的就是最终会进词条的内容。
 */
@Component
public class WorkbenchService {

    private final ChapterLoader chapterLoader;
    private final LocalResultStore resultStore;
    private final MemoryStoreFactory memoryStores;
    private final StudioSettingsStore settingsStore;

    public WorkbenchService(ChapterLoader chapterLoader,
                            LocalResultStore resultStore,
                            MemoryStoreFactory memoryStores,
                            StudioSettingsStore settingsStore) {
        this.chapterLoader = chapterLoader;
        this.resultStore = resultStore;
        this.memoryStores = memoryStores;
        this.settingsStore = settingsStore;
    }

    // ---------------------------------------------------------------- 结构

    public record ChapterRow(String id, String label, String title, int volume, int order,
                             int words, boolean extracted, int characters, int relations,
                             int rejected, boolean reviewed, String note) {
    }

    public record PersonRow(String name, String quote, int count, List<String> chapters,
                            String decision, String aliasOf, String note, int mergedFrom) {

        public boolean isDropped() {
            return WorkbenchMemory.DROP.equals(decision);
        }

        public boolean isKept() {
            return WorkbenchMemory.KEEP.equals(decision);
        }

        public boolean isAlias() {
            return WorkbenchMemory.ALIAS.equals(decision);
        }
    }

    public record RelationRow(String key, String from, String to, String kind, String quote,
                              String chapter, String decision, String note, boolean conflict) {

        public boolean isConfirmed() {
            return WorkbenchMemory.CONFIRM.equals(decision);
        }

        public boolean isRejected() {
            return WorkbenchMemory.REJECT.equals(decision);
        }
    }

    public record Stats(int chapterCount, int volumeCount, long totalWords, int extractedChapters,
                        double extractPercent, int peopleCount, int singleChapterPeople,
                        int relationCount, int rejectedTotal, int reviewedChapters,
                        int keptPeople, int droppedPeople, int aliasPeople, int confirmedRelations,
                        int rejectedRelations, int conflictRelations) {
    }

    public record Snapshot(List<ChapterRow> chapters, List<PersonRow> people,
                           List<RelationRow> relations, Stats stats, List<Integer> volumes) {
    }

    public record SettingsView(String baseUrl, String model, int numCtx, double temperature,
                               int numPredict, int chunkChars, String keepAlive, int timeoutSeconds,
                               String configPath, boolean configExists) {
    }

    // ---------------------------------------------------------------- 装配

    public Snapshot snapshot(BookEnv book) {
        WorkbenchMemory memory = memoryStores.forBook(book).load();
        List<Chapter> chapters = safeChapters(book);
        Map<String, LocalResultStore.StoredExtraction> extractions = new LinkedHashMap<>();
        for (LocalResultStore.StoredExtraction e : resultStore.loadAll(book.paths())) {
            extractions.put(e.chapterId(), e);
        }

        List<ChapterRow> chapterRows = new ArrayList<>(chapters.size());
        Set<Integer> volumeSet = new LinkedHashSet<>();
        Map<String, List<String>> rawPeople = new LinkedHashMap<>();
        Map<String, String> rawQuotes = new LinkedHashMap<>();
        List<RelationRow> relationRows = new ArrayList<>();

        for (Chapter c : chapters) {
            if (c.volume() != null) {
                volumeSet.add(c.volume());
            }
            LocalResultStore.StoredExtraction e = extractions.get(c.id());
            WorkbenchMemory.ChapterReview review = memory.chapter(c.id());
            chapterRows.add(new ChapterRow(c.id(), c.label(), c.title(),
                    c.volume() == null ? 0 : c.volume(), c.order(), c.words(),
                    e != null,
                    e == null ? 0 : e.characters().size(),
                    e == null ? 0 : e.relations().size(),
                    e == null ? 0 : e.rejected(),
                    review != null && review.reviewed(),
                    review == null ? "" : review.note()));

            if (e == null) {
                continue;
            }
            for (LocalResultStore.StoredCharacter sc : e.characters()) {
                String name = sc.name();
                if (name == null || name.isBlank()) {
                    continue;
                }
                List<String> seen = rawPeople.computeIfAbsent(name, k -> new ArrayList<>());
                if (seen.isEmpty() || !seen.get(seen.size() - 1).equals(c.id())) {
                    seen.add(c.id());
                }
                rawQuotes.putIfAbsent(name, sc.quote() == null ? "" : sc.quote());
            }
            for (LocalResultStore.StoredRelation sr : e.relations()) {
                String key = sr.from() + "|" + sr.to() + "|" + sr.kind();
                WorkbenchMemory.RelationDecision d = memory.relation(key);
                relationRows.add(new RelationRow(key, sr.from(), sr.to(), sr.kind(),
                        sr.quote(), c.id(),
                        d == null ? "" : d.decision(), d == null ? "" : d.note(), false));
            }
        }

        // 同一对人物被抽出多个互斥类型（实测约占关系对的 1/4）—— 只提示，不替人裁决
        Map<String, Set<String>> kindsByPair = new LinkedHashMap<>();
        for (RelationRow r : relationRows) {
            kindsByPair.computeIfAbsent(pairKey(r.from(), r.to()), k -> new LinkedHashSet<>()).add(r.kind());
        }
        for (int i = 0; i < relationRows.size(); i++) {
            RelationRow r = relationRows.get(i);
            Set<String> kinds = kindsByPair.get(pairKey(r.from(), r.to()));
            if (kinds != null && kinds.size() > 1) {
                relationRows.set(i, new RelationRow(r.key(), r.from(), r.to(), r.kind(), r.quote(),
                        r.chapter(), r.decision(), r.note(), true));
            }
        }

        List<PersonRow> people = mergePeople(rawPeople, rawQuotes, memory);
        relationRows.sort(Comparator.comparing(RelationRow::kind).thenComparing(RelationRow::from));

        int reviewed = (int) chapterRows.stream().filter(ChapterRow::reviewed).count();
        int extracted = (int) chapterRows.stream().filter(ChapterRow::extracted).count();
        int livePeople = (int) people.stream().filter(p -> !p.isDropped()).count();
        int single = (int) people.stream().filter(p -> !p.isDropped() && p.count() == 1).count();
        int kept = (int) people.stream().filter(PersonRow::isKept).count();
        int dropped = (int) people.stream().filter(PersonRow::isDropped).count();
        int aliased = (int) people.stream().filter(p -> p.mergedFrom() > 0).count();
        int confirmed = (int) relationRows.stream().filter(RelationRow::isConfirmed).count();
        int rejectedRels = (int) relationRows.stream().filter(RelationRow::isRejected).count();
        int conflicts = (int) relationRows.stream().filter(RelationRow::conflict).count();
        long totalWords = chapterRows.stream().mapToLong(ChapterRow::words).sum();
        int rejectedTotal = chapterRows.stream().mapToInt(ChapterRow::rejected).sum();

        Stats stats = new Stats(chapterRows.size(), volumeSet.size(), totalWords, extracted,
                chapterRows.isEmpty() ? 0 : Math.round(extracted * 1000.0 / chapterRows.size()) / 10.0,
                livePeople, single, relationRows.size(), rejectedTotal, reviewed,
                kept, dropped, aliased, confirmed, rejectedRels, conflicts);

        return new Snapshot(chapterRows, people, relationRows, stats, new ArrayList<>(volumeSet));
    }

    /**
     * 应用记忆后的人名列表。
     *
     * <p>被 drop 的名字**保留在列表里**（打上标记），只是默认不显示 ——
     * 完全摘掉会让「忽略」变成不可撤销的操作，这是之前踩过的坑。
     */
    private List<PersonRow> mergePeople(Map<String, List<String>> raw,
                                        Map<String, String> quotes,
                                        WorkbenchMemory memory) {
        Map<String, Set<String>> merged = new LinkedHashMap<>();
        Map<String, Integer> aliasCount = new LinkedHashMap<>();
        Map<String, String> canonicalQuote = new LinkedHashMap<>();

        for (Map.Entry<String, List<String>> entry : raw.entrySet()) {
            String name = entry.getKey();
            if (memory.isDropped(name)) {
                merged.computeIfAbsent(name, k -> new LinkedHashSet<>()).addAll(entry.getValue());
                canonicalQuote.putIfAbsent(name, quotes.getOrDefault(name, ""));
                continue;
            }
            String canonical = memory.resolveName(name);
            if (!canonical.equals(name) && memory.isDropped(canonical)) {
                // 归并目标被忽略时，把别名本身也留成一条，避免凭空消失
                canonical = name;
            }
            merged.computeIfAbsent(canonical, k -> new LinkedHashSet<>()).addAll(entry.getValue());
            canonicalQuote.putIfAbsent(canonical, quotes.getOrDefault(name, ""));
            if (!canonical.equals(name)) {
                aliasCount.merge(canonical, 1, Integer::sum);
            }
        }

        List<PersonRow> rows = new ArrayList<>(merged.size());
        for (Map.Entry<String, Set<String>> entry : merged.entrySet()) {
            String name = entry.getKey();
            WorkbenchMemory.PersonDecision d = memory.person(name);
            rows.add(new PersonRow(name,
                    canonicalQuote.getOrDefault(name, ""),
                    entry.getValue().size(), new ArrayList<>(entry.getValue()),
                    d == null ? "" : d.decision(),
                    d == null ? "" : d.aliasOf(),
                    d == null ? "" : d.note(),
                    aliasCount.getOrDefault(name, 0)));
        }
        rows.sort(Comparator.comparingInt(PersonRow::count).reversed().thenComparing(PersonRow::name));
        return rows;
    }

    // ---------------------------------------------------------------- 筛选

    public List<ChapterRow> filterChapters(Snapshot s, String volume, String status, String q) {
        String query = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        return s.chapters().stream().filter(c -> {
            if (volume != null && !volume.isBlank() && !"all".equals(volume)
                    && !String.valueOf(c.volume()).equals(volume)) {
                return false;
            }
            switch (status == null ? "all" : status) {
                case "done" -> {
                    if (!c.extracted()) {
                        return false;
                    }
                }
                case "todo" -> {
                    if (c.extracted()) {
                        return false;
                    }
                }
                case "reviewed" -> {
                    if (!c.reviewed()) {
                        return false;
                    }
                }
                case "unreviewed" -> {
                    if (c.reviewed()) {
                        return false;
                    }
                }
                default -> {
                }
            }
            if (query.isEmpty()) {
                return true;
            }
            return (nullSafe(c.label()) + nullSafe(c.title()) + nullSafe(c.id()))
                    .toLowerCase(Locale.ROOT).contains(query);
        }).toList();
    }

    public List<PersonRow> filterPeople(Snapshot s, String filter, String q) {
        String mode = filter == null || filter.isBlank() ? "active" : filter;
        String query = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        return s.people().stream().filter(p -> {
            switch (mode) {
                case "all" -> {
                }
                case "multi" -> {
                    if (p.isDropped() || p.count() < 2) {
                        return false;
                    }
                }
                case "single" -> {
                    if (p.isDropped() || p.count() != 1) {
                        return false;
                    }
                }
                case "undecided" -> {
                    if (p.isDropped() || !p.decision().isEmpty()) {
                        return false;
                    }
                }
                case "kept" -> {
                    if (!p.isKept()) {
                        return false;
                    }
                }
                case "dropped" -> {
                    if (!p.isDropped()) {
                        return false;
                    }
                }
                default -> {
                    // active：默认视图，隐藏已忽略
                    if (p.isDropped()) {
                        return false;
                    }
                }
            }
            if (query.isEmpty()) {
                return true;
            }
            return p.name().toLowerCase(Locale.ROOT).contains(query)
                    || nullSafe(p.quote()).toLowerCase(Locale.ROOT).contains(query);
        }).toList();
    }

    public List<RelationRow> filterRelations(Snapshot s, String kind, String decision) {
        String k = kind == null || kind.isBlank() ? "all" : kind;
        String d = decision == null || decision.isBlank() ? "active" : decision;
        return s.relations().stream().filter(r -> {
            if (!"all".equals(k) && !k.equals(r.kind())) {
                return false;
            }
            return switch (d) {
                case "all" -> true;
                case "confirm" -> r.isConfirmed();
                case "reject" -> r.isRejected();
                case "undecided" -> !r.isConfirmed() && !r.isRejected();
                case "conflict" -> r.conflict();
                default -> !r.isRejected();
            };
        }).toList();
    }

    /** 同一对人物不分甲乙，正反两条要落到同一个键上。 */
    private static String pairKey(String a, String b) {
        String x = a == null ? "" : a;
        String y = b == null ? "" : b;
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    /** 别名归并时可选的目标：排除自己与已忽略的人。 */
    public List<String> aliasCandidates(Snapshot s) {
        return s.people().stream().filter(p -> !p.isDropped()).map(PersonRow::name).toList();
    }

    public SettingsView settingsView() {
        ModelSettings s = settingsStore.load();
        return new SettingsView(s.getBaseUrl(), s.getModel(), s.getNumCtx(), s.getTemperature(),
                s.getNumPredict(), s.getChunkChars(), s.getKeepAlive(), s.getTimeoutSeconds(),
                settingsStore.file().toString(), settingsStore.exists());
    }

    private List<Chapter> safeChapters(BookEnv book) {
        try {
            return chapterLoader.loadAll(book.paths());
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private static String nullSafe(String v) {
        return v == null ? "" : v;
    }
}
