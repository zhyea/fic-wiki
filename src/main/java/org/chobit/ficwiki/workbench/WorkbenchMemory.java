package org.chobit.ficwiki.workbench;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 工作台记忆：人工判定与审稿进度。
 *
 * <p>为什么单独存一份而不是「直接在词条 front matter 里改」：抽取结果是机器产物，
 * 每重抽一次就会覆盖；人工判定必须活在被覆盖之外，重抽后仍然生效。
 * 因此记忆按「名字 / 关系三元组 / 章节」为键独立落盘，与抽取结果解耦。
 *
 * <p>三类判定的语义：
 * <ul>
 *   <li>人物 {@code keep/drop/alias} —— 剔除称谓噪声、把绰号并到本名；</li>
 *   <li>关系 {@code confirm/reject} —— 确认共现证据真的读得出这层关系；</li>
 *   <li>章节 {@code reviewed} —— 这章人工过完了，别再重复看。</li>
 * </ul>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class WorkbenchMemory {

    public static final String KEEP = "keep";
    public static final String DROP = "drop";
    public static final String ALIAS = "alias";
    public static final String CONFIRM = "confirm";
    public static final String REJECT = "reject";

    private Map<String, PersonDecision> people = new LinkedHashMap<>();
    private Map<String, RelationDecision> relations = new LinkedHashMap<>();
    private Map<String, ChapterReview> chapters = new LinkedHashMap<>();

    public Map<String, PersonDecision> getPeople() {
        return people;
    }

    public void setPeople(Map<String, PersonDecision> people) {
        this.people = people == null ? new LinkedHashMap<>() : people;
    }

    public Map<String, RelationDecision> getRelations() {
        return relations;
    }

    public void setRelations(Map<String, RelationDecision> relations) {
        this.relations = relations == null ? new LinkedHashMap<>() : relations;
    }

    public Map<String, ChapterReview> getChapters() {
        return chapters;
    }

    public void setChapters(Map<String, ChapterReview> chapters) {
        this.chapters = chapters == null ? new LinkedHashMap<>() : chapters;
    }

    // ---------------------------------------------------------------- 判定

    public PersonDecision person(String name) {
        return people.get(name);
    }

    public void decidePerson(String name, String decision, String aliasOf, String note) {
        if (name == null || name.isBlank()) {
            return;
        }
        if (decision == null || decision.isBlank()) {
            people.remove(name);
            return;
        }
        String d = decision.strip();
        if (!KEEP.equals(d) && !DROP.equals(d) && !ALIAS.equals(d)) {
            throw new IllegalArgumentException("未知的人物判定: " + decision);
        }
        if (ALIAS.equals(d) && (aliasOf == null || aliasOf.isBlank())) {
            throw new IllegalArgumentException("别名判定必须指明归并到谁");
        }
        people.put(name, new PersonDecision(d, aliasOf == null ? "" : aliasOf.strip(),
                note == null ? "" : note.strip()));
    }

    public RelationDecision relation(String key) {
        return relations.get(key);
    }

    public void decideRelation(String key, String decision, String note) {
        if (key == null || key.isBlank()) {
            return;
        }
        if (decision == null || decision.isBlank()) {
            relations.remove(key);
            return;
        }
        String d = decision.strip();
        if (!CONFIRM.equals(d) && !REJECT.equals(d)) {
            throw new IllegalArgumentException("未知的关系判定: " + decision);
        }
        relations.put(key, new RelationDecision(d, note == null ? "" : note.strip()));
    }

    public ChapterReview chapter(String id) {
        return chapters.get(id);
    }

    public void reviewChapter(String id, boolean reviewed, String note) {
        if (id == null || id.isBlank()) {
            return;
        }
        String n = note == null ? "" : note.strip();
        if (!reviewed && n.isEmpty()) {
            chapters.remove(id);
            return;
        }
        chapters.put(id, new ChapterReview(reviewed, n));
    }

    /**
     * 把名字解析到它的最终本体：别名链只走一跳。
     *
     * <p>只走一跳是有意的 —— 别名套别名会形成环（A→B、B→A），
     * 一圈兜死不如老实停在第一跳。
     */
    public String resolveName(String name) {
        PersonDecision d = people.get(name);
        if (d == null || !ALIAS.equals(d.decision())) {
            return name;
        }
        String target = d.aliasOf();
        if (target == null || target.isBlank() || target.equals(name)) {
            return name;
        }
        return target;
    }

    public boolean isDropped(String name) {
        PersonDecision d = people.get(name);
        return d != null && DROP.equals(d.decision());
    }

    public boolean isRejected(String relationKey) {
        RelationDecision d = relations.get(relationKey);
        return d != null && REJECT.equals(d.decision());
    }

    public boolean isConfirmed(String relationKey) {
        RelationDecision d = relations.get(relationKey);
        return d != null && CONFIRM.equals(d.decision());
    }

    // ---------------------------------------------------------------- 结构

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PersonDecision(String decision, String aliasOf, String note) {

        /** 派生判断不进 YAML —— 记忆文件是给人读和手改的。 */
        @JsonIgnore
        public boolean isKeep() {
            return KEEP.equals(decision);
        }

        @JsonIgnore
        public boolean isDrop() {
            return DROP.equals(decision);
        }

        @JsonIgnore
        public boolean isAlias() {
            return ALIAS.equals(decision);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RelationDecision(String decision, String note) {

        @JsonIgnore
        public boolean isConfirmed() {
            return CONFIRM.equals(decision);
        }

        @JsonIgnore
        public boolean isRejected() {
            return REJECT.equals(decision);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ChapterReview(boolean reviewed, String note) {
    }
}
