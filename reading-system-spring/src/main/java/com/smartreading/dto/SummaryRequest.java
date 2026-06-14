package com.smartreading.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class SummaryRequest {
    /** text / chapter / book / analyze */
    private String type;

    /** text / chapter / book */
    private String scope;

    /** quality / fast */
    private String summaryMode;

    /** fast / balanced / quality */
    private String profile;

    private String content;
    private String title;
    private Integer bookId;
    private Integer chapterId;
    private Integer chapterNo;
    private Integer chunkId;
    private List<ChapterDto> chapters;
    private Integer maxLength;
    private Boolean returnChunks;

    /** Force regenerate even if cached summary exists. */
    private Boolean regenerate;

    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ChapterDto {
        private String title;
        private String content;
    }
}
