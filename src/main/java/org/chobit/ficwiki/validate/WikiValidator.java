package org.chobit.ficwiki.validate;

import org.chobit.ficwiki.ai.ExtractionSchema;
import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.Relation;
import org.chobit.ficwiki.wiki.EntityCatalog;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 词条校验。合并阶段的承诺（关系两端都有词条、出处可核对）在这里兑现 —— 否则
 * merge 打印「跳过 N 条」只是自我表扬，谁也不知道产物干不干净。
 *
 * <p>判级原则：<b>会让站点出现死链或读不出内容的算 ERROR</b>，需要人判断但站点还能跑的算 WARN。
 */
public final class WikiValidator {

    /** [[c0001]] 或 [[c0001|第一折]]。 */
    private static final Pattern WIKI_LINK = Pattern.compile("\\[\\[([^\\[\\]|]+)(?:\\|[^\\[\\]]*)?]]");

    private WikiValidator() {
    }

    /** 默认前缀：单书时代留下的叫法，调用方不传就用它（测试与老调用点不动）。 */
    public static final String DEFAULT_WIKI = "content/wiki";

    public static List<Issue> validate(EntityCatalog catalog, List<Chapter> chapters) {
        return validate(catalog, chapters, DEFAULT_WIKI);
    }

    /**
     * @param wikiPrefix 词条目录在提示里的写法（如 {@code content/books/yedaoji/wiki}）。
     *                   多书之后目录不再是固定的 content/wiki，硬编码会把问题指到错的路径上。
     */
    public static List<Issue> validate(EntityCatalog catalog, List<Chapter> chapters, String wikiPrefix) {
        String prefix = wikiPrefix == null || wikiPrefix.isBlank()
                ? DEFAULT_WIKI
                : wikiPrefix.strip().replace('\\', '/');
        List<Issue> issues = new ArrayList<>();

        for (String err : catalog.errors()) {
            issues.add(Issue.error("EN000", prefix, 0, "词条解析失败: " + err));
        }

        Set<String> chapterIds = new HashSet<>();
        for (Chapter c : chapters) {
            chapterIds.add(c.id());
        }
        Map<String, Entity> byId = catalog.byId();

        // id 唯一性：catalog.byId 是覆盖式写入，重复必须从原始列表里查
        Set<String> seen = new HashSet<>();
        Set<String> duplicated = new LinkedHashSet<>();
        for (Entity e : catalog.entities()) {
            String id = e.id() == null ? "" : e.id().strip();
            if (id.isEmpty()) {
                issues.add(Issue.error("EN001", fileOf(e, prefix), 0, "id 为空"));
            } else if (!seen.add(id)) {
                duplicated.add(id);
            }
        }
        for (String id : duplicated) {
            issues.add(Issue.error("EN002", fileOf(byId.get(id), prefix), 0, "id 重复: " + id));
        }

        // 别名归属：同一别名挂到多个词条，搜索与双链会随机落到其中一个
        Map<String, List<String>> aliasOwners = new LinkedHashMap<>();
        for (Entity e : catalog.entities()) {
            for (String alias : e.aliases()) {
                if (alias == null || alias.isBlank()) {
                    continue;
                }
                aliasOwners.computeIfAbsent(alias.strip(), k -> new ArrayList<>()).add(e.id());
            }
        }
        aliasOwners.forEach((alias, owners) -> {
            if (owners.size() > 1) {
                issues.add(Issue.warn("EN030", fileOf(byId.get(owners.get(0)), prefix), 0,
                        "别名「" + alias + "」被多个词条占用: " + String.join("、", owners)));
            }
        });

        int drafts = 0;
        int quotedRelations = 0;

        for (Entity e : catalog.entities()) {
            String file = fileOf(e, prefix);
            if (e.title() == null || e.title().isBlank()) {
                issues.add(Issue.error("EN003", file, 0, "title 为空"));
            }
            if (e.type() == null) {
                issues.add(Issue.error("EN004", file, 0, "type 缺失或非法"));
            }
            if (e.firstAppear() != null && !e.firstAppear().isBlank()
                    && !chapterIds.contains(e.firstAppear())) {
                issues.add(Issue.error("EN005", file, 0,
                        "firstAppear 指向不存在的章节: " + e.firstAppear()));
            }
            if (!e.published()) {
                drafts++;
            }

            Map<String, Set<String>> kindsByTarget = new LinkedHashMap<>();
            for (Relation r : e.relations()) {
                String target = r.target() == null ? "" : r.target().strip();
                if (target.isEmpty()) {
                    issues.add(Issue.error("EN010", file, 0, "relation 缺 target"));
                    continue;
                }
                if (target.equals(e.id())) {
                    issues.add(Issue.warn("EN013", file, 0, "relation 指向自己: " + target));
                } else if (!byId.containsKey(target)) {
                    issues.add(Issue.error("EN011", file, 0,
                            "悬空双链：relation target 不存在 —— " + target));
                }
                String kind = r.kind() == null ? "" : r.kind().strip();
                if (!ExtractionSchema.RELATION_KINDS.contains(kind)) {
                    issues.add(Issue.error("EN012", file, 0,
                            "关系类型不在受控词表: 「" + kind + "」，允许 " + ExtractionSchema.RELATION_KINDS));
                }
                if (r.quote() == null || r.quote().isBlank()) {
                    issues.add(Issue.warn("EN014", file, 0, "关系缺原文引用: " + target + "/" + kind));
                } else {
                    quotedRelations++;
                }
                for (String ref : r.sourceRefs()) {
                    if (ref == null || ref.isBlank() || !chapterIds.contains(ref.strip())) {
                        issues.add(Issue.warn("EN015", file, 0,
                                "sourceRefs 指向不存在的章节: " + ref + "（" + target + "）"));
                    }
                }
                kindsByTarget.computeIfAbsent(target, k -> new LinkedHashSet<>()).add(kind);
            }

            // 同一对关系被抽出两种互斥类型（实测出现过「同门」与「敌对」并存）
            kindsByTarget.forEach((target, kinds) -> {
                if (kinds.size() > 1) {
                    issues.add(Issue.warn("EN016", file, 0,
                            "同一对象有多个关系类型，需人工裁一条: " + target + " → " + kinds));
                }
            });

            for (String link : links(e.body())) {
                if (!chapterIds.contains(link) && !byId.containsKey(link)) {
                    issues.add(Issue.error("EN020", file, 0, "死链：[[" + link + "]] 既不是章节也不是词条"));
                }
            }
        }

        if (drafts > 0) {
            issues.add(Issue.info("EN040", prefix, 0,
                    drafts + " 个词条仍是 draft，确认无误后改 status: published 才会进产物站"));
        }
        if (quotedRelations > 0) {
            issues.add(Issue.info("EN041", prefix, 0,
                    quotedRelations + " 条关系带原文引用（可点回章节核对）"));
        }
        return issues;
    }

    static List<String> links(String body) {
        List<String> out = new ArrayList<>();
        if (body == null || body.isBlank()) {
            return out;
        }
        Matcher m = WIKI_LINK.matcher(body);
        while (m.find()) {
            String id = m.group(1).strip();
            if (!id.isEmpty() && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /**
     * 问题定位。db 模式词条住在库里（前缀形如 {@code db:fw_entity}），不能再拼 type 目录与 .md ——
     * 指向一个不存在的文件比不指还糟。
     */
    private static String fileOf(Entity e, String prefix) {
        if (e == null) {
            return prefix;
        }
        String id = e.id() == null ? "<无id>" : e.id();
        if (prefix.startsWith("db:")) {
            return prefix + "/" + id;
        }
        String type = e.type() == null ? "unknown" : e.type().dirName();
        return prefix + "/" + type + "/" + id + ".md";
    }
}
