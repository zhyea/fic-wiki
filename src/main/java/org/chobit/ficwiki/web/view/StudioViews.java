package org.chobit.ficwiki.web.view;

import java.util.List;

/**
 * studio 页面的视图模型。
 *
 * <p>刻意用 POJO 而不是 record：Thymeleaf 的属性访问走标准 getter，
 * record 的 {@code title()} 访问器在模板里表现不稳，视图层不赌这个。
 */
public final class StudioViews {

    private StudioViews() {
    }

    /** 章节（列表行 / 阅读页共用）。 */
    public static class Chapter {

        private final String id;
        private final String label;
        private final String title;
        private final String displayTitle;
        private final int order;
        private final int volume;
        private final int words;
        private final List<String> paragraphs;

        public Chapter(String id, String label, String title, String displayTitle,
                       int order, int volume, int words, List<String> paragraphs) {
            this.id = id;
            this.label = label;
            this.title = title;
            this.displayTitle = displayTitle;
            this.order = order;
            this.volume = volume;
            this.words = words;
            this.paragraphs = paragraphs == null ? List.of() : List.copyOf(paragraphs);
        }

        public String getId() {
            return id;
        }

        public String getLabel() {
            return label;
        }

        public String getTitle() {
            return title;
        }

        public String getDisplayTitle() {
            return displayTitle;
        }

        public int getOrder() {
            return order;
        }

        public int getVolume() {
            return volume;
        }

        public int getWords() {
            return words;
        }

        public String getWordsText() {
            return String.format("%,d", words);
        }

        public List<String> getParagraphs() {
            return paragraphs;
        }
    }

    /** 卷（含其下章节，供折叠列表与泳道图共用）。 */
    public static class Volume {

        private final int index;
        private final String title;
        private final int chapterCount;
        private final long words;
        private final String from;
        private final String to;
        private final double sharePercent;
        private final List<Chapter> chapters;

        public Volume(int index, String title, int chapterCount, long words,
                      String from, String to, double sharePercent, List<Chapter> chapters) {
            this.index = index;
            this.title = title;
            this.chapterCount = chapterCount;
            this.words = words;
            this.from = from;
            this.to = to;
            this.sharePercent = sharePercent;
            this.chapters = chapters == null ? List.of() : List.copyOf(chapters);
        }

        public int getIndex() {
            return index;
        }

        public String getTitle() {
            return title;
        }

        public int getChapterCount() {
            return chapterCount;
        }

        public long getWords() {
            return words;
        }

        public String getWordsText() {
            return String.format("%,d", words);
        }

        public String getFrom() {
            return from;
        }

        public String getTo() {
            return to;
        }

        public double getSharePercent() {
            return sharePercent;
        }

        public List<Chapter> getChapters() {
            return chapters;
        }
    }

    /** 字数柱状图的一根柱。 */
    public static class Bar {

        private final String chapterId;
        private final String label;
        private final String title;
        private final int words;
        private final double heightPercent;
        private final boolean tick;

        public Bar(String chapterId, String label, String title, int words, double heightPercent, boolean tick) {
            this.chapterId = chapterId;
            this.label = label;
            this.title = title;
            this.words = words;
            this.heightPercent = heightPercent;
            this.tick = tick;
        }

        public String getChapterId() {
            return chapterId;
        }

        public String getLabel() {
            return label;
        }

        public String getTitle() {
            return title;
        }

        public int getWords() {
            return words;
        }

        public String getWordsText() {
            return String.format("%,d", words);
        }

        public double getHeightPercent() {
            return heightPercent;
        }

        public boolean isTick() {
            return tick;
        }
    }

    /** 总览看板。 */
    public static class Dashboard {

        private final String novelTitle;
        private final String author;
        private final String summary;
        private final int chapterCount;
        private final long totalWords;
        private final int volumeCount;
        private final int avgWords;
        private final int hashWarnings;
        private final int entityCount;
        private final Chapter longest;
        private final Chapter shortest;
        private final List<Volume> volumes;
        private final List<Bar> bars;
        private final String model;
        private final String baseUrl;
        private final int numCtx;
        private final boolean wikiPresent;
        private final String error;

        public Dashboard(String novelTitle, String author, String summary, int chapterCount, long totalWords,
                         int volumeCount, int avgWords, int hashWarnings, int entityCount,
                         Chapter longest, Chapter shortest, List<Volume> volumes, List<Bar> bars,
                         String model, String baseUrl, int numCtx, boolean wikiPresent, String error) {
            this.novelTitle = novelTitle;
            this.author = author;
            this.summary = summary;
            this.chapterCount = chapterCount;
            this.totalWords = totalWords;
            this.volumeCount = volumeCount;
            this.avgWords = avgWords;
            this.hashWarnings = hashWarnings;
            this.entityCount = entityCount;
            this.longest = longest;
            this.shortest = shortest;
            this.volumes = volumes;
            this.bars = bars;
            this.model = model;
            this.baseUrl = baseUrl;
            this.numCtx = numCtx;
            this.wikiPresent = wikiPresent;
            this.error = error;
        }

        public String getNovelTitle() {
            return novelTitle;
        }

        public String getAuthor() {
            return author;
        }

        public String getSummary() {
            return summary;
        }

        public int getChapterCount() {
            return chapterCount;
        }

        public long getTotalWords() {
            return totalWords;
        }

        public String getTotalWordsText() {
            return String.format("%,d", totalWords);
        }

        public int getVolumeCount() {
            return volumeCount;
        }

        public int getAvgWords() {
            return avgWords;
        }

        public String getAvgWordsText() {
            return String.format("%,d", avgWords);
        }

        public int getHashWarnings() {
            return hashWarnings;
        }

        public int getEntityCount() {
            return entityCount;
        }

        public Chapter getLongest() {
            return longest;
        }

        public Chapter getShortest() {
            return shortest;
        }

        public List<Volume> getVolumes() {
            return volumes;
        }

        public List<Bar> getBars() {
            return bars;
        }

        public String getModel() {
            return model;
        }

        public String getBaseUrl() {
            return baseUrl;
        }

        public int getNumCtx() {
            return numCtx;
        }

        public boolean isWikiPresent() {
            return wikiPresent;
        }

        public String getError() {
            return error;
        }
    }

    /** 关系图索引行。 */
    public static class EntityRow {

        private final String id;
        private final String title;
        private final String initial;
        private final String type;
        private final String typeLabel;
        private final String faction;
        private final String factionColor;
        private final int degree;
        private final int relationCount;

        public EntityRow(String id, String title, String initial, String type, String typeLabel,
                         String faction, String factionColor, int degree, int relationCount) {
            this.id = id;
            this.title = title;
            this.initial = initial;
            this.type = type;
            this.typeLabel = typeLabel;
            this.faction = faction;
            this.factionColor = factionColor;
            this.degree = degree;
            this.relationCount = relationCount;
        }

        public String getId() {
            return id;
        }

        public String getTitle() {
            return title;
        }

        public String getInitial() {
            return initial;
        }

        public String getType() {
            return type;
        }

        public String getTypeLabel() {
            return typeLabel;
        }

        public String getFaction() {
            return faction;
        }

        public String getFactionColor() {
            return factionColor;
        }

        public int getDegree() {
            return degree;
        }

        public int getRelationCount() {
            return relationCount;
        }
    }
}
