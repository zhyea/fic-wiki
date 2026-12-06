package org.chobit.ficwiki.wiki;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.chobit.ficwiki.config.WikiProperties;
import org.chobit.ficwiki.model.AiMeta;
import org.chobit.ficwiki.model.Entity;
import org.chobit.ficwiki.model.EntityStatus;
import org.chobit.ficwiki.model.EntityType;
import org.chobit.ficwiki.model.Relation;
import org.mybatis.spring.SqlSessionTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 词条主存储（{@code fw_entity} / {@code fw_entity_relation}）。
 *
 * <p>词条住在库里，{@code wiki/**&#47;*.md} 只是导入源与留档快照：studio 的浏览/编辑、check、build
 * 都走这里，不再解析 md。md → 库的搬运由 {@code entity-import} 命令一次性完成。
 *
 * <p>{@code source} 列记「这一行最后被谁写过」：
 * {@link #SOURCE_IMPORT} / {@link #SOURCE_MERGE} / {@link #SOURCE_EDIT}。merge 重抽时据此
 * 跳过人工写过的词条 —— 机器产物不能悄悄盖掉人的修订，这条比省一次 --force 重要。
 *
 * <p>脏数据不拖垮整页：字段解析失败按保守值回退（type=null、status=draft、集合=空），
 * 该词条照常显示，问题进日志。一条脏 type 就让整个关系图打不开是不可接受的。
 */
@Component
public class EntityStore {

    public static final String SOURCE_IMPORT = "import";
    public static final String SOURCE_MERGE = "merge";
    public static final String SOURCE_EDIT = "edit";

    private static final Logger log = LoggerFactory.getLogger(EntityStore.class);

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> OBJECT_MAP = new TypeReference<>() {
    };

    private final WikiProperties props;
    private final SqlSessionTemplate sqlSession;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();

    public EntityStore(WikiProperties props,
                       SqlSessionTemplate sqlSession,
                       PlatformTransactionManager txManager) {
        this.props = props;
        this.sqlSession = sqlSession;
        this.tx = new TransactionTemplate(txManager);
    }

    /** 库存储依赖数据库；file 模式下没有地方存词条。 */
    public boolean enabled() {
        return props.memory() == null || props.memory().isDb();
    }

    /** 全书词条（含关系）。库不可用时抛 {@link DataAccessException}，由调用方决定回退还是报错。 */
    public List<Entity> loadAll(String bookCode) {
        if (!enabled() || bookCode == null || bookCode.isBlank()) {
            return List.of();
        }
        List<EntityRow> rows = mapper().selectByBook(bookCode);
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<String, List<Relation>> relations = relationsByEntity(bookCode);
        List<Entity> out = new ArrayList<>(rows.size());
        for (EntityRow r : rows) {
            out.add(toEntity(r, relations.getOrDefault(r.entityId(), List.of())));
        }
        return out;
    }

    public int count(String bookCode) {
        if (!enabled()) {
            return 0;
        }
        return mapper().count(bookCode);
    }

    /** id → source，给 merge 判断「这条是人写的还是机器写的」。 */
    public Map<String, String> sourceOf(String bookCode) {
        Map<String, String> out = new LinkedHashMap<>();
        if (!enabled()) {
            return out;
        }
        for (EntitySourceRow row : mapper().selectSources(bookCode)) {
            out.put(row.entityId(), row.source());
        }
        return out;
    }

    /**
     * 写入一条词条。事务内先 upsert 主行、再整块重写关系 —— 半途失败不会留下
     * 「主行说有关系、关系表却是空的」这种状态。
     */
    public void save(String bookCode, Entity e, String source) throws IOException {
        if (!enabled()) {
            throw new IOException("当前是 file 模式（wiki.memory.mode=file），没有地方保存词条");
        }
        if (e == null || e.id() == null || e.id().isBlank()) {
            throw new IOException("词条 id 为空，无法保存");
        }
        try {
            tx.executeWithoutResult(status -> {
                EntityMapper mapper = mapper();
                mapper.upsert(bookCode, e.id(),
                        e.type() == null ? null : e.type().code(),
                        e.title() == null ? "" : e.title(),
                        writeJson(e.aliases()), writeJson(e.tags()),
                        e.status().code(), e.spoilerLevel(), e.firstAppear(), e.faction(),
                        e.portrait(), writeJsonOrNull(e.properties()), writeJsonOrNull(e.ai()),
                        e.body(), source == null ? SOURCE_EDIT : source);
                mapper.deleteRelations(bookCode, e.id());
                int seq = 0;
                for (Relation r : e.relations()) {
                    mapper.insertRelation(bookCode, e.id(), seq++, r.target(), r.kind(),
                            r.note() == null ? "" : r.note(), writeRefs(r.sourceRefs()), r.quote());
                }
            });
        } catch (DataAccessException ex) {
            throw new IOException("写词条库失败: " + ex.getMostSpecificCause().getMessage(), ex);
        }
    }

    /** 删掉一条词条（含关系）。返回是否真的删掉了主行。 */
    public boolean delete(String bookCode, String entityId) throws IOException {
        if (!enabled()) {
            throw new IOException("当前是 file 模式（wiki.memory.mode=file），没有词条库可清理");
        }
        try {
            Boolean removed = tx.execute(status -> {
                EntityMapper mapper = mapper();
                mapper.deleteRelations(bookCode, entityId);
                return mapper.delete(bookCode, entityId) > 0;
            });
            return Boolean.TRUE.equals(removed);
        } catch (DataAccessException ex) {
            throw new IOException("删除词条失败: " + ex.getMostSpecificCause().getMessage(), ex);
        }
    }

    // ---------------------------------------------------------------- 内部

    private EntityMapper mapper() {
        return sqlSession.getMapper(EntityMapper.class);
    }

    private Entity toEntity(EntityRow r, List<Relation> relations) {
        return new Entity(r.entityId(), typeOf(r.type()), r.title(),
                readList(r.aliasesJson()), readList(r.tagsJson()), statusOf(r.status()),
                r.spoilerLevel(), r.firstAppear(), r.faction(), r.portrait(),
                relations, readMap(r.propertiesJson()), readAi(r.aiJson()), r.body());
    }

    private static EntityType typeOf(String raw) {
        try {
            return EntityType.fromCode(raw);
        } catch (IllegalArgumentException e) {
            log.warn("词条类型无法识别，按未分类处理: {}", raw);
            return null;
        }
    }

    private static EntityStatus statusOf(String raw) {
        try {
            return EntityStatus.fromCode(raw);
        } catch (IllegalArgumentException e) {
            log.warn("词条状态无法识别，按 draft 处理: {}", raw);
            return EntityStatus.DRAFT;
        }
    }

    private Map<String, List<Relation>> relationsByEntity(String bookCode) {
        List<EntityRelationRow> rows = mapper().selectRelationsByBook(bookCode);
        Map<String, List<Relation>> out = new LinkedHashMap<>();
        for (EntityRelationRow r : rows) {
            out.computeIfAbsent(r.entityId(), k -> new ArrayList<>())
                    .add(new Relation(r.target(), r.kind(), r.note(),
                            readRefs(r.sourceRefs()), r.quote()));
        }
        return out;
    }

    private String writeJson(List<String> values) {
        if (values == null || values.isEmpty()) {
            return "[]";
        }
        return writeJsonOrNull(values);
    }

    private String writeJsonOrNull(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Map<?, ?> map && map.isEmpty()) {
            return null;
        }
        try {
            return json.writeValueAsString(value);
        } catch (IOException e) {
            throw new IllegalStateException("序列化 JSON 列失败", e);
        }
    }

    /** 关系里的 sourceRefs 存成 varchar 列，用逗号分隔：出处 id 不会有逗号，够用且能直接 where。 */
    private static String writeRefs(List<String> refs) {
        return refs == null ? "" : String.join(",", refs);
    }

    private static List<String> readRefs(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return List.of(raw.split("\\s*,\\s*"));
    }

    private List<String> readList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            return json.readValue(raw, STRING_LIST);
        } catch (IOException e) {
            log.warn("JSON 数组列解析失败，按空处理: {}", raw);
            return List.of();
        }
    }

    private Map<String, Object> readMap(String raw) {
        if (raw == null || raw.isBlank()) {
            return Map.of();
        }
        try {
            return json.readValue(raw, OBJECT_MAP);
        } catch (IOException e) {
            log.warn("properties 列解析失败，按空处理: {}", raw);
            return Map.of();
        }
    }

    private AiMeta readAi(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return json.readValue(raw, AiMeta.class);
        } catch (IOException e) {
            log.warn("ai 列解析失败，按无元数据处理: {}", raw);
            return null;
        }
    }
}
