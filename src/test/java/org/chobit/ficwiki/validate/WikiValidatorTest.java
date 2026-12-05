package org.chobit.ficwiki.validate;

import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityStatus;
import org.chobit.ficwiki.model.EntityType;
import org.chobit.ficwiki.model.Relation;
import org.chobit.ficwiki.wiki.EntityCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 词条校验。merge 打印的「跳过 N 条」在这里被兑现 —— 只要还存在悬空双链或越界关系类型，
 * 门禁就必须红。
 */
class WikiValidatorTest {

    private static Chapter chapter(String id, int order) {
        return new Chapter(id, "第" + order + "折", "折名" + order, 1, order,
                null, List.of(), List.of(), "", 1000, "", "正文");
    }

    private static Entity entity(String id, String title, List<String> aliases,
                                String firstAppear, List<Relation> relations, String body) {
        return new Entity(id, EntityType.CHARACTER, title, aliases, List.of(),
                EntityStatus.DRAFT, 0, firstAppear, null, null, relations, Map.of(), null, body);
    }

    private static Entity person(String id, String title) {
        return entity(id, title, List.of(), "c0001", List.of(), "正文");
    }

    private static EntityCatalog catalog(List<Entity> entities) {
        Map<String, Entity> byId = new LinkedHashMap<>();
        for (Entity e : entities) {
            byId.put(e.id(), e);
        }
        return new EntityCatalog(entities, List.of(), byId);
    }

    private static boolean has(List<Issue> issues, String code) {
        return issues.stream().anyMatch(i -> i.code().equals(code));
    }

    private static Issue find(List<Issue> issues, String code) {
        return issues.stream().filter(i -> i.code().equals(code)).findFirst().orElse(null);
    }

    private static List<Chapter> twoChapters() {
        return List.of(chapter("c0001", 1), chapter("c0002", 2));
    }

    @Test
    @DisplayName("干净的词条集合不报 ERROR")
    void cleanCatalogPasses() {
        Entity a = entity("char-a", "甲", List.of("阿甲"), "c0001",
                List.of(new Relation("char-b", "同门", null, List.of("c0001"), "甲与乙同门")),
                "首次出现于 [[c0001]]。");
        List<Issue> issues = WikiValidator.validate(catalog(List.of(a, person("char-b", "乙"))), twoChapters());

        assertFalse(issues.stream().anyMatch(i -> i.level() == Severity.ERROR),
                "干净数据不该报错: " + issues);
    }

    @Test
    @DisplayName("relation target 不存在 → 悬空双链 ERROR")
    void danglingRelationIsError() {
        Entity a = entity("char-a", "甲", List.of(), "c0001",
                List.of(new Relation("char-ghost", "盟友", null, List.of("c0001"), "甲与鬼")), "");

        Issue issue = find(WikiValidator.validate(catalog(List.of(a)), twoChapters()), "EN011");
        assertEquals(Severity.ERROR, issue.level());
        assertTrue(issue.message().contains("char-ghost"));
    }

    @Test
    @DisplayName("关系类型不在受控词表 → ERROR")
    void unknownKindIsError() {
        Entity a = entity("char-a", "甲", List.of(), "c0001",
                List.of(new Relation("char-b", "暧昧", null, List.of("c0001"), "甲与乙")), "");

        Issue issue = find(WikiValidator.validate(catalog(List.of(a, person("char-b", "乙"))), twoChapters()), "EN012");
        assertEquals(Severity.ERROR, issue.level());
        assertTrue(issue.message().contains("暧昧"));
    }

    @Test
    @DisplayName("firstAppear 与正文 [[链接]] 指向不存在的章节 → ERROR")
    void brokenChapterLinksAreErrors() {
        Entity a = entity("char-a", "甲", List.of(), "c9999", List.of(), "见 [[c0001]] 与 [[c8888]]。");

        List<Issue> issues = WikiValidator.validate(catalog(List.of(a)), twoChapters());
        assertEquals(Severity.ERROR, find(issues, "EN005").level());
        Issue dead = find(issues, "EN020");
        assertEquals(Severity.ERROR, dead.level());
        assertTrue(dead.message().contains("c8888"));
        assertFalse(dead.message().contains("c0001"), "存在的章节不该被当作死链");
    }

    @Test
    @DisplayName("同一对象两种关系类型 → WARN，交人工裁")
    void conflictingKindsWarn() {
        Entity a = entity("char-a", "甲", List.of(), "c0001", List.of(
                new Relation("char-b", "同门", null, List.of("c0001"), "同门"),
                new Relation("char-b", "敌对", null, List.of("c0001"), "敌对")), "");

        List<Issue> issues = WikiValidator.validate(catalog(List.of(a, person("char-b", "乙"))), twoChapters());
        Issue issue = find(issues, "EN016");
        assertEquals(Severity.WARN, issue.level());
        assertFalse(issues.stream().anyMatch(i -> i.level() == Severity.ERROR));
    }

    @Test
    @DisplayName("同一别名被两个词条占用 → WARN")
    void duplicateAliasWarns() {
        Entity a = entity("char-a", "甲", List.of("小甲"), "c0001", List.of(), "");
        Entity b = entity("char-b", "乙", List.of("小甲"), "c0001", List.of(), "");

        Issue issue = find(WikiValidator.validate(catalog(List.of(a, b)), twoChapters()), "EN030");
        assertEquals(Severity.WARN, issue.level());
        assertTrue(issue.message().contains("小甲"));
    }

    @Test
    @DisplayName("id 重复 → ERROR（catalog 按 id 覆盖，不能只看 byId）")
    void duplicateIdIsError() {
        List<Entity> entities = new ArrayList<>();
        entities.add(person("char-a", "甲"));
        entities.add(person("char-a", "甲的二份"));

        assertTrue(has(WikiValidator.validate(catalog(entities), twoChapters()), "EN002"));
    }

    @Test
    @DisplayName("[[c0001|第一折]] 这种带别名的链接也要认出章节 id")
    void linkWithLabelParsed() {
        assertEquals(List.of("c0001", "char-a"), WikiValidator.links("见 [[c0001|第一折]] 与 [[char-a]]，重复 [[c0001]]。"));
    }
}
