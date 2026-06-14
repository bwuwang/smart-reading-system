package com.smartreading.bookpipeline.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Entity
@Table(name = "retrieval_chunk_vectors")
public class RetrievalChunkVectorEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "retrieval_chunk_id", nullable = false, unique = true)
    private RetrievalChunkEntity retrievalChunk;

    @Column(name = "embedding_model", nullable = false, length = 100)
    private String embeddingModel;

    @Column(name = "vector_dim", nullable = false)
    private Integer vectorDim;

    @Column(name = "embedding", nullable = false, columnDefinition = "vector(1024)")
    private String embedding;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    public Long getId() {
        return id;
    }

    public RetrievalChunkEntity getRetrievalChunk() {
        return retrievalChunk;
    }

    public String getEmbeddingModel() {
        return embeddingModel;
    }

    public Integer getVectorDim() {
        return vectorDim;
    }

    public String getEmbedding() {
        return embedding;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public void setRetrievalChunk(RetrievalChunkEntity retrievalChunk) {
        this.retrievalChunk = retrievalChunk;
    }

    public void setEmbeddingModel(String embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    public void setVectorDim(Integer vectorDim) {
        this.vectorDim = vectorDim;
    }

    public void setEmbedding(String embedding) {
        this.embedding = embedding;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }
}

