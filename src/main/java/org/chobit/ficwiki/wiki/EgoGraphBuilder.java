package org.chobit.ficwiki.wiki;

import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.Relation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 王者荣耀式 ego 图布局：中心卡 + 环形邻居 + 确定性三角函数坐标（不用力导向算法）。
 *
 * <p>邻居去重按「对方实体」合并：同一对实体既可能被中心声明，也可能被对方反向声明，
 * 合并后 kind 用「／」连接，direction 记 {@code out} / {@code in} / {@code both}。
 */
public final class EgoGraphBuilder {

    public static final int CARD_W = 128;
    public static final int CARD_H = 56;
    public static final int CENTER_W = 176;
    public static final int CENTER_H = 64;
    public static final int MIN_CANVAS_W = 720;
    public static final int MIN_CANVAS_H = 480;

    private static final Map<String, String> KIND_COLOR = new LinkedHashMap<>();
    private static final Set<String> DASHED = Set.of("同门", "主仆", "敌对");
    private static final Set<String> DOTTED = Set.of("宿敌");

    private static final String[] FACTION_COLORS = {
            "#185FA5", "#0F6E56", "#993556", "#534AB7", "#BA7517", "#A32D2D", "#1D9E75", "#5F5E5A"
    };

    static {
        KIND_COLOR.put("血亲", "#A32D2D");
        KIND_COLOR.put("师徒", "#0F6E56");
        KIND_COLOR.put("同门", "#1D9E75");
        KIND_COLOR.put("盟友", "#185FA5");
        KIND_COLOR.put("主仆", "#534AB7");
        KIND_COLOR.put("恋慕", "#993556");
        KIND_COLOR.put("敌对", "#BA7517");
        KIND_COLOR.put("宿敌", "#5F5E5A");
    }

    private EgoGraphBuilder() {
    }

    public static EgoLayout build(Entity center, EntityCatalog catalog) {
        Map<String, Node> nodes = new LinkedHashMap<>();
        int unresolved = 0;

        for (Relation r : center.relations()) {
            Entity other = catalog.byId().get(r.target());
            if (other == null) {
                unresolved++;
                continue;
            }
            nodes.computeIfAbsent(other.id(), k -> new Node(other))
                    .addKind(r.kind(), "out");
        }

        for (Entity e : catalog.entities()) {
            if (e.id().equals(center.id())) {
                continue;
            }
            for (Relation r : e.relations()) {
                if (!center.id().equals(r.target())) {
                    continue;
                }
                nodes.computeIfAbsent(e.id(), k -> new Node(e)).addKind(r.kind(), "in");
            }
        }

        List<Node> list = new ArrayList<>(nodes.values());
        list.sort((a, b) -> a.id.compareTo(b.id));

        // 半径随邻居数增长，保证相邻卡片不叠：周长 ≥ n × (卡宽 + 间隙)
        int n = list.size();
        int radius = n == 0 ? 160 : Math.max(160, (int) Math.ceil(n * (CARD_W + 8) / (2 * Math.PI)));
        int width = Math.max(MIN_CANVAS_W, radius * 2 + 220);
        int height = Math.max(MIN_CANVAS_H, radius * 2 + 170);
        int cx = width / 2;
        int cy = height / 2;

        for (int i = 0; i < n; i++) {
            double angle = Math.toRadians(-90 + 360.0 / n * i);
            Node node = list.get(i);
            node.x = (int) Math.round(cx + radius * Math.cos(angle));
            node.y = (int) Math.round(cy + radius * Math.sin(angle));
            node.left = node.x - CARD_W / 2;
            node.top = node.y - CARD_H / 2;
            node.labelX = (cx + node.x) / 2;
            node.labelY = (cy + node.y) / 2 - 6;
        }

        return new EgoLayout(center, list, unresolved, width, height, cx, cy);
    }

    public static String colorOf(String kind) {
        if (kind == null) {
            return "#8A8F98";
        }
        for (String k : kind.split("／")) {
            String c = KIND_COLOR.get(k.trim());
            if (c != null) {
                return c;
            }
        }
        return "#8A8F98";
    }

    public static String styleOf(String kind) {
        if (kind == null) {
            return "solid";
        }
        for (String k : kind.split("／")) {
            String t = k.trim();
            if (DASHED.contains(t)) {
                return "dashed";
            }
            if (DOTTED.contains(t)) {
                return "dotted";
            }
        }
        return "solid";
    }

    public static String factionColor(String faction) {
        if (faction == null || faction.isBlank()) {
            return "#5F5E5A";
        }
        int idx = Math.floorMod(faction.hashCode(), FACTION_COLORS.length);
        return FACTION_COLORS[idx];
    }

    public static String initialOf(String title) {
        if (title == null || title.isBlank()) {
            return "?";
        }
        int cp = title.codePointAt(0);
        return new String(Character.toChars(cp));
    }

    /** 邻居节点（POJO：Thymeleaf 走标准 getter）。 */
    public static class Node {

        private final String id;
        private final String title;
        private final String initial;
        private final String faction;
        private final String factionColor;
        private final Set<String> kinds = new LinkedHashSet<>();
        private boolean out;
        private boolean in;
        private int x;
        private int y;
        private int left;
        private int top;
        private int labelX;
        private int labelY;

        Node(Entity e) {
            this.id = e.id();
            this.title = e.title();
            this.initial = initialOf(e.title());
            this.faction = e.faction();
            this.factionColor = factionColor(e.faction());
        }

        void addKind(String kind, String direction) {
            if (kind != null && !kind.isBlank()) {
                kinds.add(kind.trim());
            }
            if ("in".equals(direction)) {
                in = true;
            } else {
                out = true;
            }
        }

        public String getId() {
            return id;
        }

        public String getTitle() {
            return title;
        }

        public String getInitial() {
            return initial;
        }

        public String getFaction() {
            return faction;
        }

        public String getFactionColor() {
            return factionColor;
        }

        /** 关系标签：多种关系并列时用「／」连接；仅被对方声明时前缀 ←。 */
        public String getKindLabel() {
            String joined = kinds.isEmpty() ? "未标注" : String.join("／", kinds);
            if (in && !out) {
                return "← " + joined;
            }
            return joined;
        }

        public String getColor() {
            return colorOf(kinds.isEmpty() ? null : kinds.iterator().next());
        }

        public String getStyle() {
            return styleOf(kinds.isEmpty() ? null : kinds.iterator().next());
        }

        /** SVG stroke-dasharray 取值。 */
        public String getDashArray() {
            return switch (getStyle()) {
                case "dashed" -> "6 5";
                case "dotted" -> "1.5 5";
                default -> "none";
            };
        }

        public int getX() {
            return x;
        }

        public int getY() {
            return y;
        }

        public int getLeft() {
            return left;
        }

        public int getTop() {
            return top;
        }

        public int getLabelX() {
            return labelX;
        }

        public int getLabelY() {
            return labelY;
        }

        int degree() {
            return kinds.size();
        }
    }

    /** 一次 ego 图的完整布局结果。 */
    public static class EgoLayout {

        private final Entity center;
        private final List<Node> nodes;
        private final int unresolved;
        private final int width;
        private final int height;
        private final int cx;
        private final int cy;

        EgoLayout(Entity center, List<Node> nodes, int unresolved,
                  int width, int height, int cx, int cy) {
            this.center = center;
            this.nodes = nodes;
            this.unresolved = unresolved;
            this.width = width;
            this.height = height;
            this.cx = cx;
            this.cy = cy;
        }

        public int getWidth() {
            return width;
        }

        public int getHeight() {
            return height;
        }

        public int getCx() {
            return cx;
        }

        public int getCy() {
            return cy;
        }

        public String getCenterId() {
            return center.id();
        }

        public String getCenterTitle() {
            return center.title();
        }

        public String getCenterInitial() {
            return initialOf(center.title());
        }

        public String getCenterFaction() {
            return center.faction();
        }

        public String getCenterColor() {
            return factionColor(center.faction());
        }

        public String getCenterLeft() {
            return String.valueOf(cx - CENTER_W / 2);
        }

        public String getCenterTop() {
            return String.valueOf(cy - CENTER_H / 2);
        }

        public List<Node> getNodes() {
            return nodes;
        }

        public int getUnresolved() {
            return unresolved;
        }

        public boolean isEmpty() {
            return nodes.isEmpty();
        }
    }
}
