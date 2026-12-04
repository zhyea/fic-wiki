package org.chobit.ficwiki.validate;

import org.chobit.ficwiki.model.Chapter;
import org.chobit.ficwiki.util.Hashes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 章节结构校验。P0 范围：id/order 唯一与连续、必填、正文非空、
 * 以及 sourceHash 与正文的一致性（正文被手改后应重跑 import 或手工更新 hash）。
 */
public final class ChapterValidator {

    private ChapterValidator() {
    }

    public static List<Issue> validate(List<Chapter> chapters) {
        List<Issue> issues = new ArrayList<>();

        if (chapters.isEmpty()) {
            issues.add(Issue.error("CH001", "content/chapters", 0, "未加载到任何章节，目录为空或文件名不是 *.md"));
            return issues;
        }

        Map<String, Chapter> byId = new HashMap<>();
        Set<Integer> orders = new HashSet<>();

        for (Chapter c : chapters) {
            String file = "content/chapters/" + (blank(c.id()) ? "<无id>" : c.id()) + ".md";

            if (blank(c.id())) {
                issues.add(Issue.error("CH002", file, 0, "id 为空"));
            } else if (byId.put(c.id(), c) != null) {
                issues.add(Issue.error("CH003", file, 0, "id 重复: " + c.id()));
            }

            if (blank(c.title())) {
                issues.add(Issue.warn("CH004", file, 0, "title 为空"));
            }

            if (c.order() <= 0) {
                issues.add(Issue.error("CH005", file, 0, "order 必须为正整数，当前 " + c.order()));
            } else if (!orders.add(c.order())) {
                issues.add(Issue.error("CH006", file, 0, "order 重复: " + c.order()));
            }

            if (blank(c.body())) {
                issues.add(Issue.error("CH008", file, 0, "正文为空"));
            }

            if (!blank(c.sourceHash()) && Hashes.sha256(c.body()).compareTo(c.sourceHash()) != 0) {
                issues.add(Issue.warn("CH009", file, 0,
                        "sourceHash 与正文不匹配（正文被手工修改过？改动属实时请更新 hash）"));
            }
        }

        for (int expected = 1; expected <= chapters.size(); expected++) {
            if (!orders.contains(expected)) {
                issues.add(Issue.error("CH010", "content/chapters", 0, "order 不连续，缺少 " + expected));
            }
        }

        return issues;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
