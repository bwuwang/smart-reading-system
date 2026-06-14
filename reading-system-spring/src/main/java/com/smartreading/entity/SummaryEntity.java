package com.smartreading.entity;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@Entity
@Table(name = "summary_record")
public class SummaryEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(nullable = false)
    private Integer userId;

    @Column
    private Integer bookId;

    @Column
    private Integer chapterId;

    /** chunk / chapter / book */
    @Column(length = 16)
    private String summaryScope;

    /** quality / fast */
    @Column(length = 16)
    private String summaryMode;

    /** fast / balanced / quality */
    @Column(length = 16)
    private String profile;

    @Column
    private String title;

    @Column(columnDefinition = "TEXT")
    private String originalContent;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String summaryContent;

    @Column
    private Integer originalLength;

    @Column
    private Integer summaryLength;

    @Column
    private Double compressionRatio;

    @Column(columnDefinition = "TEXT")
    private String keysentences;

    /** SHA-256 of (scope + source content + key params). */
    @Column(length = 128)
    private String sourceHash;

    @Column(length = 255)
    private String modelName;

    @Column(columnDefinition = "TEXT")
    private String paramsJson;

    /** PENDING / RUNNING / SUCCESS / FAILED */
    @Column(length = 16)
    private String status;

    @Column(nullable = false, updatable = false)
    private LocalDateTime createTime;

    @Column
    private LocalDateTime updateTime;

    @Column
    private Boolean isUseful;

    @Column
    private Integer rating;

    @Column(columnDefinition = "TEXT")
    private String userComment;

    @PrePersist
    protected void onCreate() {
        this.createTime = LocalDateTime.now();
        this.updateTime = LocalDateTime.now();
        if (this.status == null || this.status.isBlank()) {
            this.status = "SUCCESS";
        }
    }

    @PreUpdate
    protected void onUpdate() {
        this.updateTime = LocalDateTime.now();
    }
}
