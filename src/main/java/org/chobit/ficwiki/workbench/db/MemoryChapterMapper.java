package org.chobit.ficwiki.workbench.db;

import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 章节过目状态的读写。 */
@Mapper
public interface MemoryChapterMapper {

    @Select("select chapter_id, reviewed, note from fw_memory_chapter "
            + "where book_code = #{bookCode} order by chapter_id")
    @ConstructorArgs({
            @Arg(column = "chapter_id", javaType = String.class),
            @Arg(column = "reviewed", javaType = boolean.class),
            @Arg(column = "note", javaType = String.class)
    })
    List<ChapterRow> selectByBook(@Param("bookCode") String bookCode);

    @Insert("insert into fw_memory_chapter(book_code, chapter_id, reviewed, note) "
            + "values(#{bookCode}, #{chapterId}, #{reviewed}, #{note}) "
            + "on duplicate key update reviewed = values(reviewed), note = values(note)")
    int upsert(@Param("bookCode") String bookCode,
               @Param("chapterId") String chapterId,
               @Param("reviewed") boolean reviewed,
               @Param("note") String note);

    @Delete("delete from fw_memory_chapter where book_code = #{bookCode} and chapter_id = #{chapterId}")
    int delete(@Param("bookCode") String bookCode, @Param("chapterId") String chapterId);

    @Delete("delete from fw_memory_chapter where book_code = #{bookCode}")
    int deleteAll(@Param("bookCode") String bookCode);

    @Select("select count(*) from fw_memory_chapter where book_code = #{bookCode}")
    int count(@Param("bookCode") String bookCode);
}
