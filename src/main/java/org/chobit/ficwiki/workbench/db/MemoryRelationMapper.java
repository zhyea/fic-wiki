package org.chobit.ficwiki.workbench.db;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 关系判定的读写；键是 {@code from|to|kind} 原样字符串。 */
@Mapper
public interface MemoryRelationMapper {

    @Select("select relation_key, decision, note from fw_memory_relation "
            + "where book_code = #{bookCode} order by relation_key")
    @ConstructorArgs({
            @Arg(column = "relation_key", javaType = String.class),
            @Arg(column = "decision", javaType = String.class),
            @Arg(column = "note", javaType = String.class)
    })
    List<RelationRow> selectByBook(@Param("bookCode") String bookCode);

    @Insert("insert into fw_memory_relation(book_code, relation_key, decision, note) "
            + "values(#{bookCode}, #{relationKey}, #{decision}, #{note}) "
            + "on duplicate key update decision = values(decision), note = values(note)")
    int upsert(@Param("bookCode") String bookCode,
               @Param("relationKey") String relationKey,
               @Param("decision") String decision,
               @Param("note") String note);

    @Delete("delete from fw_memory_relation where book_code = #{bookCode} and relation_key = #{relationKey}")
    int delete(@Param("bookCode") String bookCode, @Param("relationKey") String relationKey);

    @Delete("delete from fw_memory_relation where book_code = #{bookCode}")
    int deleteAll(@Param("bookCode") String bookCode);

    @Select("select count(*) from fw_memory_relation where book_code = #{bookCode}")
    int count(@Param("bookCode") String bookCode);
}
