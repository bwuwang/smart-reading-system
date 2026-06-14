package com.smartreading.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Chunk 摘要质检记录（仅用于摘要模块质量检测，不参与业务主流程）。
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "summary_chunk_record")
public class SummaryChunkRecordEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    /** 关联 summary_record.id（可空：用于“生成阶段”先落质检数据） */
    @Column
    private Integer summaryRecordId;

    @Column(nullable = false)
    private Integer userId;

    @Column
    private Integer bookId;

    @Column
    private Integer chapterId;

    /** chapter / book（来自 summary_scope） */
    @Column(length = 16)
    private String summaryScope;

    /** quality / fast */
    @Column(length = 16)
    private String summaryMode;

    /** fast / balanced / quality */
    @Column(length = 16)
    private String profile;

    /** 源 chunk id（若有） */
    @Column
    private Integer chunkId;

    /** 在返回 chunkSummaries 中的位置（从 1 开始） */
    @Column
    private Integer chunkOrder;

    /** 同一次摘要请求的追踪ID，便于按次排查 */
    @Column(length = 64, nullable = false)
    private String traceId;

    /** generated(生成完成即写入) / linked(与summary_record绑定后补写，可选) */
    @Column(length = 16)
    private String stage;

    /** chunk 原文长度（字符） */
    @Column
    private Integer sourceLength;

    /** chunk 摘要长度（字符） */
    @Column
    private Integer summaryLength;

    /** chunk 摘要内容（用于人工抽检） */
    @Column(columnDefinition = "TEXT")
    private String summaryContent;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createTime;

    @PrePersist
    protected void onCreate() {
        this.createTime = LocalDateTime.now();
    }
}
