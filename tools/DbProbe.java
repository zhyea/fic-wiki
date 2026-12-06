import java.sql.*;

public class DbProbe {
    public static void main(String[] args) throws Exception {
        String url = "jdbc:mysql://127.0.0.1:3306/" + args[0]
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&connectTimeout=2000";
        try (Connection c = DriverManager.getConnection(url, user(), password())) {
            System.out.println("== " + args[0] + " ==");
            try (Statement st = c.createStatement()) {
                ResultSet rs = st.executeQuery("show tables");
                while (rs.next()) {
                    System.out.println("table: " + rs.getString(1));
                }
            }
            for (String t : new String[]{"fw_memory_person", "fw_memory_relation", "fw_memory_chapter", "fw_memory_meta"}) {
                try (Statement st = c.createStatement()) {
                    ResultSet rs = st.executeQuery("select * from " + t);
                    ResultSetMetaData md = rs.getMetaData();
                    StringBuilder cols = new StringBuilder();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        cols.append(md.getColumnLabel(i)).append(' ');
                    }
                    System.out.println("-- " + t + " [" + cols.toString().trim() + "]");
                    int n = 0;
                    while (rs.next()) {
                        StringBuilder row = new StringBuilder();
                        for (int i = 1; i <= md.getColumnCount(); i++) {
                            row.append(md.getColumnLabel(i)).append('=').append(rs.getString(i)).append("; ");
                        }
                        System.out.println("   " + row);
                        n++;
                    }
                    System.out.println("   rows=" + n);
                } catch (SQLException e) {
                    System.out.println("-- " + t + " 读取失败: " + e.getMessage());
                }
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
