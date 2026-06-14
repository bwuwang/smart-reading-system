package com.smartreading.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SummaryResponse {

    private Boolean success;
    private String error;
    private String title;
    private Integer originalLength;
    private String summary;
    private Integer summaryLength;
    private Double compressionRatio;
    private List<String> keysentences;
    private ChunkInfo chunks;
    private Integer totalChapters;
    private List<ChapterSummary> chapterSummaries;
    private String bookSummary;
    private List<Integer> selectedChapterNos;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChunkInfo {
        private Integer totalChunks;
        private String chunkStrategy;
        private List<ChunkSummary> chunkSummaries;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChunkSummary {
        private Integer chunkId;
        private Integer contentLength;
        private String summary;
    }

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChapterSummary {
        private String chapterTitle;
        private Integer contentLength;
        private List<String> keysentences;
        private String summary;
        private Integer summaryLength;
    }
}
