import java.sql.*;

/**
 * 把旧结构（无 book_code）的判定表按「改名留档 → 新表 → 按书回填」迁到多书结构。
 *
 * <p>当前业务表已统一 {@code fw_} 前缀；本工具只服务于「旧结构 → 多书结构」这一次性迁移，
 * 因此 {@code copy} 的源表仍是历史留档名 {@code memory_*_v1}（留档表不改名，迟早整体删掉）。
 *
 * 用法：
 *   java tools/DbMigrate.java rename <db>   旧表 → *_v1（schema.sql 会随后建新表）
 *   java tools/DbMigrate.java copy   <db> <bookCode>   从 *_v1 回填到新表
 *   java tools/DbMigrate.java show   <db>   打印当前四张表的行数
 */
public class DbMigrate {

    private static final String[] TABLES =
            {"fw_memory_person", "fw_memory_relation", "fw_memory_chapter", "fw_memory_meta"};

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        String db = args[1];
        String url = "jdbc:mysql://127.0.0.1:3306/" + db
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=2000";
        try (Connection c = DriverManager.getConnection(url, user(), password())) {
            switch (mode) {
                case "rename" -> rename(c);
                case "copy" -> copy(c, args[2]);
                case "show" -> show(c);
                default -> System.out.println("未知模式: " + mode);
            }
        }
    }

    private static void rename(Connection c) throws SQLException {
        for (String t : TABLES) {
            if (!hasColumn(c, t, "book_code")) {
                try (Statement st = c.createStatement()) {
                    st.execute("rename table " + t + " to " + t + "_v1");
                    System.out.println("renamed: " + t + " -> " + t + "_v1");
                }
            } else {
                System.out.println("skip（已有 book_code）: " + t);
            }
        }
    }

    private static void copy(Connection c, String bookCode) throws SQLException {
        c.setAutoCommit(false);
        try (Statement st = c.createStatement()) {
            int people = st.executeUpdate("insert into fw_memory_person(book_code, name, decision, alias_of, note, updated_at) "
                    + "select '" + bookCode + "', name, decision, alias_of, note, updated_at from memory_person_v1");
            int rels = st.executeUpdate("insert into fw_memory_relation(book_code, relation_key, decision, note, updated_at) "
                    + "select '" + bookCode + "', relation_key, decision, note, updated_at from memory_relation_v1");
            int chaps = st.executeUpdate("insert into fw_memory_chapter(book_code, chapter_id, reviewed, note, updated_at) "
                    + "select '" + bookCode + "', chapter_id, reviewed, note, updated_at from memory_chapter_v1");
            int meta = st.executeUpdate("insert into fw_memory_meta(book_code, k, v, updated_at) "
                    + "select '" + bookCode + "', k, v, updated_at from memory_meta_v1");
            c.commit();
            System.out.printf("copied into book %s: person=%d relation=%d chapter=%d meta=%d%n",
                    bookCode, people, rels, chaps, meta);
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(true);
        }
    }

    private static void show(Connection c) throws SQLException {
        for (String t : TABLES) {
            String sql = hasColumn(c, t, "book_code")
                    ? "select book_code, count(*) n from " + t + " group by book_code"
                    : "select '（旧结构）' book_code, count(*) n from " + t;
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
                StringBuilder sb = new StringBuilder("-- " + t + ": ");
                while (rs.next()) {
                    sb.append(rs.getString(1)).append('=').append(rs.getInt(2)).append("  ");
                }
                System.out.println(sb);
            } catch (SQLException e) {
                System.out.println("-- " + t + ": 不存在（" + e.getMessage() + "）");
            }
        }
    }

    private static boolean hasColumn(Connection c, String table, String column) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "select count(*) from information_schema.columns "
                        + "where table_schema = database() and table_name = ? and column_name = ?")) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    /** 口令不进代码：-Dficwiki.db.password 或环境变量 FIC_WIKI_DB_PASSWORD。 */
    private static String password() {
        String v = System.getProperty("ficwiki.db.password");
        if (v == null || v.isBlank()) {
            v = System.getenv("FIC_WIKI_DB_PASSWORD");
        }
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("缺口令：用 -Dficwiki.db.password=... 或环境变量 FIC_WIKI_DB_PASSWORD");
        }
        return v;
    }

    private static String user() {
        String v = System.getProperty("ficwiki.db.user");
        return v == null || v.isBlank() ? "root" : v;
    }
}
