package org.chobit.ficwiki.book;

/**
 * 书单里的一行（给下拉框和列表用）。{@code chapters} 是现存章节文件数，扫目录得到，很便宜。
 */
public record BookRef(String code, String title, String author, String status, int chapters) {

    public boolean isArchived() {
        return "archived".equalsIgnoreCase(status);
    }
}
