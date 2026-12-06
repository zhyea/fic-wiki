package org.chobit.ficwiki.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 书配置表单的规范化与校验。
 *
 * <p>base-url 会原样拼进产物里的 href，写错不是"看起来歪一点"，而是整站链接全废。
 * 实测踩过：把一个裸 {@code /} 当成路径交给 shell，最后一路写进 book.yml 的是
 * {@code /D:/Program Files/.../PortableGit/}。所以这里按输入形态钉一遍。
 */
class BookFormTest {

    private static String base(String input, List<String> errors) {
        return BookForm.normalizeBase(input, errors);
    }

    @Test
    @DisplayName("空值 = 用全局默认（相对路径模式）")
    void emptyFallsBackToDefault() {
        List<String> errors = new ArrayList<>();
        assertNull(base("", errors));
        assertTrue(errors.isEmpty());
    }

    @Test
    @DisplayName("补前导与结尾斜杠，/ 与 /repo 两种写法都收")
    void addsSlashes() {
        List<String> errors = new ArrayList<>();
        assertEquals("/", base("/", errors));
        assertEquals("/repo/", base("/repo", errors));
        assertEquals("/repo/", base("repo", errors));
        assertEquals("/a/b/", base("/a/b", errors));
        assertTrue(errors.isEmpty(), "合法输入不该报错: " + errors);
    }

    @Test
    @DisplayName("带盘符 / 空格 / 反斜杠 / .. 的前缀直接拒掉")
    void rejectsNonUrlPrefix() {
        for (String bad : List.of("/D:/Program Files/Git/", "C:/repo", "/a b/", "\\repo\\", "/a/../b/")) {
            List<String> errors = new ArrayList<>();
            assertNull(base(bad, errors), "不该接受: " + bad);
            assertEquals(1, errors.size(), "每个非法值都要给出原因: " + bad);
        }
    }

    @Test
    @DisplayName("书名必填，status 只能是既定枚举")
    void validatesTitleAndStatus() {
        BookForm form = new BookForm();
        form.setTitle("  ");
        form.setStatus("published");
        List<String> errors = new ArrayList<>();
        form.toMeta(bookEnv(), errors);

        assertTrue(errors.stream().anyMatch(e -> e.contains("书名不能为空")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("status")));
    }

    @Test
    @DisplayName("卷信息不能被保存表单冲掉")
    void keepsVolumes() {
        BookForm form = new BookForm();
        form.setTitle("妖刀记");
        List<String> errors = new ArrayList<>();
        var meta = form.toMeta(bookEnv(), errors);

        assertTrue(errors.isEmpty(), "不该报错: " + errors);
        assertEquals(List.of(new org.chobit.ficwiki.book.BookMeta.Volume(1, "第一卷")), meta.volumes());
    }

    private static org.chobit.ficwiki.book.BookEnv bookEnv() {
        var paths = new org.chobit.ficwiki.book.BookPaths("yedaoji",
                java.nio.file.Path.of("content/books/yedaoji"),
                java.nio.file.Path.of("content/books/yedaoji/chapters"),
                java.nio.file.Path.of("content/books/yedaoji/wiki"),
                java.nio.file.Path.of("content/books/yedaoji/_ai"),
                java.nio.file.Path.of("content/books/yedaoji/_review"),
                java.nio.file.Path.of("dist/yedaoji"));
        var meta = new org.chobit.ficwiki.book.BookMeta("yedaoji", "妖刀记", "默默猴", "", "draft",
                "D:/zhy/妖刀记.txt", List.of(new org.chobit.ficwiki.book.BookMeta.Volume(1, "第一卷")), null);
        var ref = new org.chobit.ficwiki.book.BookRef("yedaoji", "妖刀记", "默默猴", "draft", 130);
        return new org.chobit.ficwiki.book.BookEnv(ref, meta, paths,
                new org.chobit.ficwiki.book.BookMetaLoader.Build("/", false, true, 2), null);
    }
}
