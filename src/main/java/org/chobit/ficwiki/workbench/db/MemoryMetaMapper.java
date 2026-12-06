package org.chobit.ficwiki.workbench.db;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 每本书的机器状态（首次迁移时间等）。与判定表同库，省得在 content/ 里再存一份机器产物。
 */
@Mapper
public interface MemoryMetaMapper {

    @Select("select v from fw_memory_meta where book_code = #{bookCode} and k = #{key}")
    String get(@Param("bookCode") String bookCode, @Param("key") String key);

    @Insert("insert into fw_memory_meta(book_code, k, v) values(#{bookCode}, #{key}, #{value}) "
            + "on duplicate key update v = values(v)")
    int put(@Param("bookCode") String bookCode, @Param("key") String key, @Param("value") String value);

    /** 这本书最近一次判定的时间：三张表取最大，用来做「库与快照是否同步」的对账。 */
    @Select("select max(t) from ("
            + "select max(updated_at) t from fw_memory_person where book_code = #{bookCode} "
            + "union all select max(updated_at) from fw_memory_relation where book_code = #{bookCode} "
            + "union all select max(updated_at) from fw_memory_chapter where book_code = #{bookCode}) x")
    java.sql.Timestamp lastModified(@Param("bookCode") String bookCode);
}
