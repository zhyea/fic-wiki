package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.ai.LocalResultStore.StoredCharacter;
import org.chobit.ficwiki.ai.LocalResultStore.StoredExtraction;
import org.chobit.ficwiki.ai.LocalResultStore.StoredRelation;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.workbench.WorkbenchMemory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 合并规则。这一层决定「哪个人能建词条、关系写在哪一侧、id 稳不稳」，
 * 每条规则都对应一类真实事故，所以逐条钉住。
 */
class EntryDraftBuilderTest {

    private static Chapter chapter(String id, int order) {
        return new Chapter(id, "第" + order + "折", "折名" + order, 1, order,
                null, List.of(), List.of(), "", 1200, "", "正文");
    }

    private static StoredExtraction extraction(String chapterId, String model,
                                               List<StoredCharacter> characters,
                                               List<StoredRelation> relations) {
        return new StoredExtraction(chapterId, model, "sha256:abc", 0, characters, relations);
    }

    private static StoredCharacter person(String name, String quote) {
        return new StoredCharacter(name, List.of(), quote);
    }

    private static StoredRelation relation(String from, String to, String kind, String quote) {
        return new StoredRelation(from, to, kind, quote);
    }

    private static EntryDraftBuilder.EntryDraft find(List<EntryDraftBuilder.EntryDraft> drafts, String title) {
        return drafts.stream().filter(d -> d.title().equals(title)).findFirst().orElse(null);
    }

    @Test
    @DisplayName("别名并进本体：章数取并集，原名记进 aliases")
    void aliasMergesIntoCanonical() {
        WorkbenchMemory memory = new WorkbenchMemory();
        memory.decidePerson("小黄缨", WorkbenchMemory.ALIAS, "黄缨", "同一人，幼称");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "gpt-oss:20b", List.of(person("黄缨", "黄缨抬头")), List.of()),
                extraction("c0002", "gpt-oss:20b", List.of(person("小黄缨", "小黄缨应了一声")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        EntryDraftBuilder.EntryDraft draft = find(result.drafts(), "黄缨");
        assertNotNull(draft, "别名应并入本体而不是各建一个");
        assertEquals(2, draft.chapterCount(), "两章都要记在本体名下");
        assertEquals(List.of("小黄缨"), draft.aliases());
        assertNull(find(result.drafts(), "小黄缨"));
    }

    @Test
    @DisplayName("drop 的人不建词条，以他为端点的关系一并跳过")
    void droppedPersonTakesRelationsWithIt() {
        WorkbenchMemory memory = new WorkbenchMemory();
        memory.decidePerson("阿姊", WorkbenchMemory.DROP, "", "称谓不是人名");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                                person("阿姊", "阿姊道"),
                                person("采蓝", "采蓝道")),
                        List.of(relation("阿姊", "采蓝", "盟友", "阿姊与采蓝"))),
                extraction("c0002", "m", List.of(person("采蓝", "采蓝笑")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 1);

        assertNull(find(result.drafts(), "阿姊"));
        assertEquals(1, result.relationSkips().get(EntryDraftBuilder.RelationSkip.DROPPED));
        assertEquals(0, find(result.drafts(), "采蓝").relations().size(),
                "端点被剔除的关系不能留在另一端");
    }

    @Test
    @DisplayName("门槛：只出现一章不建词条，人工 keep 可越线")
    void thresholdRespectsKeep() {
        WorkbenchMemory memory = new WorkbenchMemory();
        memory.decidePerson("杜妆怜", WorkbenchMemory.KEEP, "", "主角");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("杜妆怜", "杜妆怜道"), person("采蓝", "采蓝道")), List.of()),
                extraction("c0002", "m", List.of(person("任宜紫", "任宜紫道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        assertNotNull(find(result.drafts(), "杜妆怜"), "keep 是人的最终决定权，可越过门槛");
        assertNull(find(result.drafts(), "采蓝"));
        assertNull(find(result.drafts(), "任宜紫"));
        assertTrue(result.belowThreshold().containsAll(List.of("采蓝", "任宜紫")));
        assertTrue(find(result.drafts(), "杜妆怜").reviewed(), "人工过过的人要标记 reviewed");
    }

    @Test
    @DisplayName("关系只写在 from 一侧，反查由 ego 图负责")
    void relationWrittenOnFromSideOnly() {
        WorkbenchMemory memory = new WorkbenchMemory();

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")),
                        List.of(relation("杜妆怜", "采蓝", "主仆", "杜妆怜收采蓝为婢"))),
                extraction("c0002", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        EntryDraftBuilder.EntryDraft owner = find(result.drafts(), "杜妆怜");
        EntryDraftBuilder.EntryDraft other = find(result.drafts(), "采蓝");
        assertEquals(1, owner.relations().size());
        assertEquals(0, other.relations().size(), "反向再写一遍只会制造不一致");
        assertEquals(1, owner.relations().get(0).sourceRefs().size(),
                "同一关系出现在多章要合并 sourceRefs");
    }

    @Test
    @DisplayName("关系两端都要有词条，缺一端就跳过并计数（不留悬空双链）")
    void relationNeedsBothEndpoints() {
        WorkbenchMemory memory = new WorkbenchMemory();

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")),
                        List.of(
                                relation("采蓝", "杜妆怜", "盟友", "采蓝与杜妆怜"),
                                relation("采蓝", "水月停轩", "盟友", "采蓝在水月停轩"))),
                extraction("c0002", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        EntryDraftBuilder.EntryDraft caiLan = find(result.drafts(), "采蓝");
        EntryDraftBuilder.EntryDraft du = find(result.drafts(), "杜妆怜");
        int kept = caiLan.relations().size() + du.relations().size();
        assertEquals(1, kept, "只保留两端都有词条的那条，「水月停轩」没有词条");
        // 盟友是对称关系，落在字典序在前的一侧；target 指向另一侧
        assertEquals(1, du.relations().size());
        assertEquals(caiLan.id(), du.relations().get(0).target());
        assertEquals(1, result.relationSkips().get(EntryDraftBuilder.RelationSkip.TARGET_MISSING));
    }

    @Test
    @DisplayName("被否决的关系不写进词条")
    void rejectedRelationIsSkipped() {
        WorkbenchMemory memory = new WorkbenchMemory();
        memory.decideRelation("杜妆怜|采蓝|师徒", WorkbenchMemory.REJECT, "原文读不出师徒");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")),
                        List.of(relation("杜妆怜", "采蓝", "师徒", "两人同席"))),
                extraction("c0002", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        assertTrue(find(result.drafts(), "杜妆怜").relations().isEmpty());
        assertEquals(1, result.relationSkips().get(EntryDraftBuilder.RelationSkip.REJECTED));
    }

    @Test
    @DisplayName("对称关系正反各抽一条时折叠成一条")
    void symmetricRelationFolded() {
        WorkbenchMemory memory = new WorkbenchMemory();

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("阿姊", "阿姊道"), person("黄缨", "黄缨道")),
                        List.of(
                                relation("阿姊", "黄缨", "血亲", "阿姊与黄缨"),
                                relation("黄缨", "阿姊", "血亲", "黄缨与阿姊"))),
                extraction("c0002", "m", List.of(
                        person("阿姊", "阿姊道"), person("黄缨", "黄缨道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        int total = result.drafts().stream().mapToInt(d -> d.relations().size()).sum();
        assertEquals(1, total, "血亲是对称关系，正反两条只能留一条");
    }

    @Test
    @DisplayName("否决记在反向三元组上也能生效")
    void rejectionMatchesEitherDirection() {
        WorkbenchMemory memory = new WorkbenchMemory();
        memory.decideRelation("采蓝|杜妆怜|盟友", WorkbenchMemory.REJECT, "按反向那条否的");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")),
                        List.of(relation("杜妆怜", "采蓝", "盟友", "两人同席"))),
                extraction("c0002", "m", List.of(
                        person("采蓝", "采蓝道"), person("杜妆怜", "杜妆怜道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        assertTrue(find(result.drafts(), "杜妆怜").relations().isEmpty());
        assertEquals(1, result.relationSkips().get(EntryDraftBuilder.RelationSkip.REJECTED));
    }

    @Test
    @DisplayName("已有词条的 id 沿用，不出新 id（URL 不能变）")
    void existingIdIsReused() {
        WorkbenchMemory memory = new WorkbenchMemory();
        Map<String, String> existing = new LinkedHashMap<>();
        existing.put("采蓝", "char-cai-lan");

        List<Chapter> chapters = List.of(chapter("c0001", 1), chapter("c0002", 2));
        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(person("采蓝", "采蓝道")), List.of()),
                extraction("c0002", "m", List.of(person("采蓝", "采蓝道")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, existing, 2);

        assertEquals("char-cai-lan", find(result.drafts(), "采蓝").id());
    }

    @Test
    @DisplayName("首次出现按 order 取，不依赖传入顺序")
    void firstAppearFollowsOrder() {
        WorkbenchMemory memory = new WorkbenchMemory();
        List<Chapter> chapters = List.of(chapter("c0002", 2), chapter("c0001", 1));

        List<StoredExtraction> extractions = List.of(
                extraction("c0001", "m", List.of(person("采蓝", "采蓝初现")), List.of()),
                extraction("c0002", "m", List.of(person("采蓝", "采蓝再现")), List.of()));

        EntryDraftBuilder.Result result = EntryDraftBuilder.build(
                chapters, extractions, memory, Map.of(), 2);

        EntryDraftBuilder.EntryDraft draft = find(result.drafts(), "采蓝");
        assertEquals("c0001", draft.firstAppear(), "传入顺序颠倒也要按 order 取首次");
        assertEquals("采蓝初现", draft.introQuote());
        assertEquals(2, draft.chapterCount());
        assertFalse(draft.reviewed());
    }
}
