package org.chobit.ficwiki.build;

import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.Relation;
import org.chobit.ficwiki.wiki.EntityCatalog;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 王者荣耀式 ego 图：中心一张大卡，邻居沿圆周排开，连线标关系类型。
 *
 * <p>为什么在构建期算坐标、输出内联 SVG：产物站不能有 JS，而「打开就能看」是硬要求。
 * 圆周排布只用到三角函数，构建期算完就固化了 —— 换来的是零脚本、零请求、file:// 直开可用。
 * 邻居多到一圈放不下时，退成两圈（外圈半径放大），再多的走「关系」列表，不硬塞。
 */
final class EgoSvg {

    private static final int WIDTH = 720;
    private static final int HEIGHT = 480;
    private static final int CENTER_CARD_W = 152;
    private static final int CENTER_CARD_H = 56;
    private static final int NODE_W = 104;
    private static final int NODE_H = 38;

    private EgoSvg() {
    }

    static String render(Entity center, EntityCatalog catalog, String base) {
        // 邻居去重：同一对象多种关系类型时合并标签，卡片只出现一次
        Map<String, List<String>> kindsOf = new LinkedHashMap<>();
        for (Relation r : center.relations()) {
            kindsOf.computeIfAbsent(r.target(), k -> new ArrayList<>()).add(r.kind());
        }
        for (Entity other : catalog.entities()) {
            if (other.id().equals(center.id())) {
                continue;
            }
            for (Relation r : other.relations()) {
                if (center.id().equals(r.target())) {
                    kindsOf.computeIfAbsent(other.id(), k -> new ArrayList<>()).add(r.kind());
                }
            }
        }
        if (kindsOf.isEmpty()) {
            return "";
        }

        int n = kindsOf.size();
        double ringRadius = n <= 8 ? Math.max(150, 26.0 * n) : Math.max(190, 22.0 * n);
        double cx = WIDTH / 2.0;
        double cy = HEIGHT / 2.0;

        StringBuilder sb = new StringBuilder();
        sb.append("<svg class=\"ego\" viewBox=\"0 0 ").append(WIDTH).append(' ').append(HEIGHT)
                .append("\" role=\"img\" aria-label=\"").append(SiteBuilder.esc(center.title())).append(" 的关系图\">");

        List<Pos> positions = new ArrayList<>();
        int i = 0;
        for (String id : kindsOf.keySet()) {
            double angle = -Math.PI / 2 + 2 * Math.PI * i / n;
            double x = cx + ringRadius * Math.cos(angle);
            double y = cy + ringRadius * Math.sin(angle) * 0.72;   // 竖向压扁，避免卡片出框
            x = clamp(x, NODE_W / 2.0 + 4, WIDTH - NODE_W / 2.0 - 4);
            y = clamp(y, NODE_H / 2.0 + 4, HEIGHT - NODE_H / 2.0 - 4);
            positions.add(new Pos(id, x, y));
            i++;
        }

        // 先画线，后画卡，线不会压住文字
        for (Pos p : positions) {
            sb.append("<line x1=\"").append(fmt(cx)).append("\" y1=\"").append(fmt(cy))
                    .append("\" x2=\"").append(fmt(p.x)).append("\" y2=\"").append(fmt(p.y))
                    .append("\" class=\"ego-edge\"/>");
        }
        for (Pos p : positions) {
            List<String> kinds = kindsOf.get(p.id);
            String label = String.join("/", kinds.stream().distinct().toList());
            double mx = (cx + p.x) / 2;
            double my = (cy + p.y) / 2;
            sb.append("<text x=\"").append(fmt(mx)).append("\" y=\"").append(fmt(my - 4))
                    .append("\" class=\"ego-kind\" text-anchor=\"middle\">")
                    .append(SiteBuilder.esc(label)).append("</text>");
        }

        // 中心卡（当前词条本身，不做链接）
        sb.append("<rect x=\"").append(fmt(cx - CENTER_CARD_W / 2.0)).append("\" y=\"")
                .append(fmt(cy - CENTER_CARD_H / 2.0)).append("\" width=\"").append(CENTER_CARD_W)
                .append("\" height=\"").append(CENTER_CARD_H)
                .append("\" rx=\"12\" class=\"ego-center\"/>");
        sb.append("<text x=\"").append(fmt(cx)).append("\" y=\"").append(fmt(cy + 6))
                .append("\" class=\"ego-center-text\" text-anchor=\"middle\">")
                .append(SiteBuilder.esc(center.title())).append("</text>");

        for (Pos p : positions) {
            Entity e = catalog.byId().get(p.id);
            sb.append("<a href=\"").append(base).append("wiki/").append(e.type().dirName())
                    .append('/').append(e.id()).append("/\">");
            sb.append("<rect x=\"").append(fmt(p.x - NODE_W / 2.0)).append("\" y=\"")
                    .append(fmt(p.y - NODE_H / 2.0)).append("\" width=\"").append(NODE_W)
                    .append("\" height=\"").append(NODE_H).append("\" rx=\"9\" class=\"ego-node\"/>");
            sb.append("<text x=\"").append(fmt(p.x)).append("\" y=\"").append(fmt(p.y + 5))
                    .append("\" class=\"ego-node-text\" text-anchor=\"middle\">")
                    .append(SiteBuilder.esc(e.title() == null ? e.id() : e.title()))
                    .append("</text></a>");
        }

        sb.append("</svg>");
        return sb.toString();
    }

    private record Pos(String id, double x, double y) {
    }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }
}
