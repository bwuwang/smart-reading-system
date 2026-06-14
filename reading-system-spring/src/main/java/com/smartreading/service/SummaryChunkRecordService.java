package com.smartreading.service;

import com.smartreading.entity.SummaryChunkRecordEntity;
import com.smartreading.repository.SummaryChunkRecordRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Slf4j
@Service
public class SummaryChunkRecordService {

    private final SummaryChunkRecordRepository summaryChunkRecordRepository;

    public SummaryChunkRecordService(SummaryChunkRecordRepository summaryChunkRecordRepository) {
        this.summaryChunkRecordRepository = summaryChunkRecordRepository;
    }

    /**
     * 独立事务写入chunk质检记录，避免受主事务回滚影响。
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void saveQualityRecords(List<SummaryChunkRecordEntity> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        summaryChunkRecordRepository.saveAll(records);
        log.info("Saved chunk quality records: {}", records.size());
    }
}

