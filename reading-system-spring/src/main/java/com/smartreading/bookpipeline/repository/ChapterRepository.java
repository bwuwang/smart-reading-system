package com.smartreading.bookpipeline.repository;

import com.smartreading.bookpipeline.entity.ChapterEntity;
import com.smartreading.entity.BookEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ChapterRepository extends JpaRepository<ChapterEntity, Long> {
    long countByBook(BookEntity book);

    List<ChapterEntity> findByBookOrderByChapterNoAsc(BookEntity book);

    void deleteByBook(BookEntity book);
}
