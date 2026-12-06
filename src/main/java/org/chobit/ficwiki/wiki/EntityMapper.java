package org.chobit.ficwiki.wiki;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 词条本体的读写。所有语句都带 book_code —— 词条按书隔离。
 *
 * <p>{@code on duplicate key update ... values(col)} 让「新建」与「覆盖」共用一条语句：
 * merge 补新词条、studio 改词条都是同一句 upsert，不用先查后写。
 *
 * <p>关系不走 diff：{@link #deleteRelations} + 逐条 {@link #insertRelation} 在同一个事务里整块重写。
 * 逐条对比能得到更小的写放大，但换不来正确性 —— 人会调顺序，seq 变了就是全变。
 */
@Mapper
public interface EntityMapper {

    String COLUMNS = "entity_id, type, title, aliases_json, tags_json, status, spoiler_level, "
            + "first_appear, faction, portrait, properties_json, ai_json, body, source";

    @Select("select " + COLUMNS + " from fw_entity where book_code = #{bookCode} order by entity_id")
    @ConstructorArgs({
            @Arg(column = "entity_id", javaType = String.class),
            @Arg(column = "type", javaType = String.class),
            @Arg(column = "title", javaType = String.class),
            @Arg(column = "aliases_json", javaType = String.class),
            @Arg(column = "tags_json", javaType = String.class),
            @Arg(column = "status", javaType = String.class),
            @Arg(column = "spoiler_level", javaType = int.class),
            @Arg(column = "first_appear", javaType = String.class),
            @Arg(column = "faction", javaType = String.class),
            @Arg(column = "portrait", javaType = String.class),
            @Arg(column = "properties_json", javaType = String.class),
            @Arg(column = "ai_json", javaType = String.class),
            @Arg(column = "body", javaType = String.class),
            @Arg(column = "source", javaType = String.class)
    })
    List<EntityRow> selectByBook(@Param("bookCode") String bookCode);

    @Select("select entity_id, seq, target, kind, note, source_refs, quote "
            + "from fw_entity_relation where book_code = #{bookCode} order by entity_id, seq")
    @ConstructorArgs({
            @Arg(column = "entity_id", javaType = String.class),
            @Arg(column = "seq", javaType = int.class),
            @Arg(column = "target", javaType = String.class),
            @Arg(column = "kind", javaType = String.class),
            @Arg(column = "note", javaType = String.class),
            @Arg(column = "source_refs", javaType = String.class),
            @Arg(column = "quote", javaType = String.class)
    })
    List<EntityRelationRow> selectRelationsByBook(@Param("bookCode") String bookCode);

    @Select("select count(*) from fw_entity where book_code = #{bookCode}")
    int count(@Param("bookCode") String bookCode);

    @Select("select entity_id, source from fw_entity where book_code = #{bookCode}")
    @ConstructorArgs({
            @Arg(column = "entity_id", javaType = String.class),
            @Arg(column = "source", javaType = String.class)
    })
    List<EntitySourceRow> selectSources(@Param("bookCode") String bookCode);

    @Insert("insert into fw_entity(book_code, entity_id, type, title, aliases_json, tags_json, status, "
            + "spoiler_level, first_appear, faction, portrait, properties_json, ai_json, body, source) "
            + "values(#{bookCode}, #{entityId}, #{type}, #{title}, #{aliasesJson}, #{tagsJson}, #{status}, "
            + "#{spoilerLevel}, #{firstAppear}, #{faction}, #{portrait}, #{propertiesJson}, #{aiJson}, "
            + "#{body}, #{source}) "
            + "on duplicate key update type = values(type), title = values(title), "
            + "aliases_json = values(aliases_json), tags_json = values(tags_json), "
            + "status = values(status), spoiler_level = values(spoiler_level), "
            + "first_appear = values(first_appear), faction = values(faction), "
            + "portrait = values(portrait), properties_json = values(properties_json), "
            + "ai_json = values(ai_json), body = values(body), source = values(source)")
    int upsert(@Param("bookCode") String bookCode,
               @Param("entityId") String entityId,
               @Param("type") String type,
               @Param("title") String title,
               @Param("aliasesJson") String aliasesJson,
               @Param("tagsJson") String tagsJson,
               @Param("status") String status,
               @Param("spoilerLevel") int spoilerLevel,
               @Param("firstAppear") String firstAppear,
               @Param("faction") String faction,
               @Param("portrait") String portrait,
               @Param("propertiesJson") String propertiesJson,
               @Param("aiJson") String aiJson,
               @Param("body") String body,
               @Param("source") String source);

    @Delete("delete from fw_entity_relation where book_code = #{bookCode} and entity_id = #{entityId}")
    int deleteRelations(@Param("bookCode") String bookCode,
                        @Param("entityId") String entityId);

    /** quote 是保留字，必须反引号。 */
    @Insert("insert into fw_entity_relation(book_code, entity_id, seq, target, kind, note, source_refs, `quote`) "
            + "values(#{bookCode}, #{entityId}, #{seq}, #{target}, #{kind}, #{note}, #{sourceRefs}, #{quote})")
    int insertRelation(@Param("bookCode") String bookCode,
                       @Param("entityId") String entityId,
                       @Param("seq") int seq,
                       @Param("target") String target,
                       @Param("kind") String kind,
                       @Param("note") String note,
                       @Param("sourceRefs") String sourceRefs,
                       @Param("quote") String quote);

    @Delete("delete from fw_entity where book_code = #{bookCode} and entity_id = #{entityId}")
    int delete(@Param("bookCode") String bookCode, @Param("entityId") String entityId);
}
