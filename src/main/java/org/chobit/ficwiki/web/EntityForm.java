package org.chobit.ficwiki.web;

import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityStatus;
import org.chobit.ficwiki.model.Relation;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 词条编辑表单。
 *
 * <p>可变 POJO 而不是 record：校验失败要回填用户刚敲的内容，可变对象最省事（与 {@link BookForm} 同理）。
 *
 * <p>aliases / tags 用「一行一个」的文本域而不是逗号分隔：别名里出现逗号（「阿七，小七」）时，
 * 逗号分隔会静默把人名劈成两个。
 */
public class EntityForm {

    private String title = "";
    private String aliases = "";
    private String tags = "";
    private String status = "draft";
    private int spoilerLevel;
    private String firstAppear = "";
    private String faction = "";
    private String body = "";
    private List<RelationForm> relations = new ArrayList<>();

    public static EntityForm of(Entity e) {
        EntityForm f = new EntityForm();
        f.title = e.title();
        f.aliases = String.join("\n", e.aliases());
        f.tags = String.join("\n", e.tags());
        f.status = e.status().code();
        f.spoilerLevel = e.spoilerLevel();
        f.firstAppear = e.firstAppear() == null ? "" : e.firstAppear();
        f.faction = e.faction() == null ? "" : e.faction();
        f.body = e.body() == null ? "" : e.body();
        for (Relation r : e.relations()) {
            RelationForm rf = new RelationForm();
            rf.target = r.target();
            rf.kind = r.kind();
            rf.note = r.note() == null ? "" : r.note();
            rf.sourceRefs = String.join(", ", r.sourceRefs());
            rf.quote = r.quote();
            f.relations.add(rf);
        }
        return f;
    }

    /**
     * 校验并转成完整的 {@link Entity}。
     *
     * <p>保存即「这一版就是真身」—— 词条住在库里，表单提交的结果直接 upsert 覆盖整行，
     * 不存在「人工版本 + 原文」两层了。AI 重抽时由 {@code source='edit'} 拦下，不会悄悄盖掉人工内容。
     *
     * <p>id / type / portrait / properties / ai 不由表单决定：id 是关系 target 的锚点，
     * type 由所在目录/入库时定，ai 段记录的是「这份内容由哪个模型产出」，人改字不该动它。
     */
    public Entity toEntity(Entity origin, List<String> errors) {
        String t = trim(title);
        if (t.isEmpty()) {
            errors.add("标题不能为空");
        }
        EntityStatus st;
        try {
            st = EntityStatus.fromCode(trim(status));
        } catch (IllegalArgumentException e) {
            errors.add("状态只能是 draft / published / archived（当前: " + status + "）");
            st = EntityStatus.DRAFT;
        }
        if (spoilerLevel < 0 || spoilerLevel > 9) {
            errors.add("剧透等级需在 0 – 9 之间");
        }
        String first = trim(firstAppear);
        if (!first.isEmpty() && !first.matches("[A-Za-z0-9._-]+")) {
            errors.add("首次出现章节只能是 c0001 这样的 id");
        }

        List<Relation> rels = new ArrayList<>();
        for (int i = 0; i < relations.size(); i++) {
            RelationForm rf = relations.get(i);
            if (rf == null || rf.blank()) {
                continue;
            }
            String target = trim(rf.target);
            if (target.isEmpty()) {
                errors.add("第 " + (i + 1) + " 条关系缺少目标词条");
                continue;
            }
            String kind = trim(rf.kind);
            if (kind.isEmpty()) {
                errors.add("第 " + (i + 1) + " 条关系缺少类型（师徒 / 敌对 / 同门 …）");
            }
            String quote = trim(rf.quote);
            if (quote.isEmpty()) {
                errors.add("第 " + (i + 1) + " 条关系缺少原文引文 —— build 期要靠它做字面校验");
            }
            rels.add(new Relation(target, kind, trim(rf.note), splitRefs(rf.sourceRefs), quote));
        }

        return new Entity(origin.id(), origin.type(),
                t.isEmpty() ? origin.title() : t,
                dedupe(lines(aliases)), dedupe(lines(tags)),
                st, spoilerLevel, first, trim(faction), origin.portrait(),
                rels, origin.properties(), origin.ai(), trim(body));
    }

    private static List<String> lines(String block) {
        if (block == null || block.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String line : block.split("\n")) {
            String v = line.strip();
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static List<String> splitRefs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String v = part.strip();
            if (!v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    private static List<String> dedupe(List<String> values) {
        return new ArrayList<>(new LinkedHashSet<>(values));
    }

    private static String trim(String v) {
        return v == null ? "" : v.strip();
    }

    // ---------------------------------------------------------------- 绑定属性

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getAliases() {
        return aliases;
    }

    public void setAliases(String aliases) {
        this.aliases = aliases;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String tags) {
        this.tags = tags;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public int getSpoilerLevel() {
        return spoilerLevel;
    }

    public void setSpoilerLevel(int spoilerLevel) {
        this.spoilerLevel = spoilerLevel;
    }

    public String getFirstAppear() {
        return firstAppear;
    }

    public void setFirstAppear(String firstAppear) {
        this.firstAppear = firstAppear;
    }

    public String getFaction() {
        return faction;
    }

    public void setFaction(String faction) {
        this.faction = faction;
    }

    public String getBody() {
        return body;
    }

    public void setBody(String body) {
        this.body = body;
    }

    public List<RelationForm> getRelations() {
        return relations;
    }

    public void setRelations(List<RelationForm> relations) {
        this.relations = relations == null ? new ArrayList<>() : relations;
    }

    /** 关系行。全空的行（前端新加但没填）在提交时直接忽略。 */
    public static class RelationForm {

        private String target = "";
        private String kind = "";
        private String note = "";
        private String sourceRefs = "";
        private String quote = "";

        boolean blank() {
            return trim(target).isEmpty() && trim(kind).isEmpty() && trim(quote).isEmpty();
        }

        public String getTarget() {
            return target;
        }

        public void setTarget(String target) {
            this.target = target;
        }

        public String getKind() {
            return kind;
        }

        public void setKind(String kind) {
            this.kind = kind;
        }

        public String getNote() {
            return note;
        }

        public void setNote(String note) {
            this.note = note;
        }

        public String getSourceRefs() {
            return sourceRefs;
        }

        public void setSourceRefs(String sourceRefs) {
            this.sourceRefs = sourceRefs;
        }

        public String getQuote() {
            return quote;
        }

        public void setQuote(String quote) {
            this.quote = quote;
        }
    }
}
