package org.chobit.ficwiki.workbench.db;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 人物判定的读写。所有语句都带 book_code —— 判定按书隔离。
 *
 * <p>{@code on duplicate key update ... values(col)} 是 MySQL/MariaDB 都认的写法：
 * 一行判定既可能是新键也可能是改值，用 upsert 省掉「先查后写」。
 */
@Mapper
public interface MemoryPersonMapper {

    @Select("select name, decision, alias_of, note from fw_memory_person "
            + "where book_code = #{bookCode} order by name")
    @ConstructorArgs({
            @Arg(column = "name", javaType = String.class),
            @Arg(column = "decision", javaType = String.class),
            @Arg(column = "alias_of", javaType = String.class),
            @Arg(column = "note", javaType = String.class)
    })
    List<PersonRow> selectByBook(@Param("bookCode") String bookCode);

    @Insert("insert into fw_memory_person(book_code, name, decision, alias_of, note) "
            + "values(#{bookCode}, #{name}, #{decision}, #{aliasOf}, #{note}) "
            + "on duplicate key update decision = values(decision), alias_of = values(alias_of), note = values(note)")
    int upsert(@Param("bookCode") String bookCode,
               @Param("name") String name,
               @Param("decision") String decision,
               @Param("aliasOf") String aliasOf,
               @Param("note") String note);

    @Delete("delete from fw_memory_person where book_code = #{bookCode} and name = #{name}")
    int delete(@Param("bookCode") String bookCode, @Param("name") String name);

    @Delete("delete from fw_memory_person where book_code = #{bookCode}")
    int deleteAll(@Param("bookCode") String bookCode);

    @Select("select count(*) from fw_memory_person where book_code = #{bookCode}")
    int count(@Param("bookCode") String bookCode);
}
