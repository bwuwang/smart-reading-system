package com.smartreading.repository;

import com.smartreading.entity.SummaryChunkRecordEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface SummaryChunkRecordRepository extends JpaRepository<SummaryChunkRecordEntity, Integer> {

    List<SummaryChunkRecordEntity> findBySummaryRecordId(Integer summaryRecordId);
}

