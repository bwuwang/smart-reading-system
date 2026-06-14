# 智能阅读系统 - 四层检索数据库设计

## 概述

为了支持**书-章-段-chunk**四层检索，以及RAG问答系统中的精确证据定位，设计以下数据库schema。

**核心目标：**
1. ✅ 支持多层次的文本导航（从书到chunk）
2. ✅ 向量检索：chunk向量存储在pgvector中
3. ✅ 精确定位：字符位置映射用于高亮
4. ✅ RAG支持：快速检索相关chunk作为LLM上下文
5. ✅ Token统计：支持按级别统计token

---

## 表结构设计

### 第1层：Books（书籍表）

```sql
CREATE TABLE books (
    book_id SERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL,                           -- 书籍所有者
    title VARCHAR(255) NOT NULL,
    content_hash VARCHAR(64),                          -- SHA256(全文)，用于去重
    total_chars INT,                                   -- 全文字符数
    total_tokens INT,                                  -- 估计的总token数
    chapters_count INT DEFAULT 0,
    sections_count INT DEFAULT 0,
    chunks_count INT DEFAULT 0,
    
    -- 摘要（各层级）
    book_level_summary TEXT,                           -- 全书摘要
    
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    
    UNIQUE(user_id, title, content_hash),
    FOREIGN KEY(user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX books_user_id_idx ON books(user_id);
CREATE INDEX books_content_hash_idx ON books(content_hash);
```

---

### 第2层：Chapters（章节表）

```sql
CREATE TABLE chapters (
    chapter_id SERIAL PRIMARY KEY,
    book_id INT NOT NULL,
    chapter_idx INT NOT NULL,                          -- 章号（0-based）
    title VARCHAR(255),
    
    -- 位置信息
    char_start INT,                                    -- 在原文中的起始字符位置
    char_end INT,                                      -- 结束位置
    
    -- 统计信息
    sections_count INT DEFAULT 0,
    chunks_count INT DEFAULT 0,
    token_count INT,
    
    -- 摘要
    chapter_level_summary TEXT,
    
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    
    UNIQUE(book_id, chapter_idx),
    FOREIGN KEY(book_id) REFERENCES books(book_id) ON DELETE CASCADE
);

CREATE INDEX chapters_book_id_idx ON chapters(book_id);
CREATE INDEX chapters_book_chapter_idx ON chapters(book_id, chapter_idx);
```

---

### 第3层：Sections（段落表）

段落是章下的自然段落（由\n\n分割）。

```sql
CREATE TABLE sections (
    section_id SERIAL PRIMARY KEY,
    chapter_id INT NOT NULL,
    book_id INT NOT NULL,
    section_idx INT NOT NULL,                          -- 段号（0-based）
    
    -- 内容
    content TEXT NOT NULL,
    
    -- 位置信息
    char_start INT,
    char_end INT,
    
    -- 统计
    chunks_count INT DEFAULT 0,
    token_count INT,
    
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    
    UNIQUE(chapter_id, section_idx),
    FOREIGN KEY(chapter_id) REFERENCES chapters(chapter_id) ON DELETE CASCADE,
    FOREIGN KEY(book_id) REFERENCES books(book_id) ON DELETE CASCADE
);

CREATE INDEX sections_chapter_id_idx ON sections(chapter_id);
CREATE INDEX sections_book_id_idx ON sections(book_id);
CREATE INDEX sections_book_chapter_section_idx ON sections(book_id, chapter_id, section_idx);
```

---

### 第4层：Chunks（文本块表）

Chunk是分块算法的最细粒度，包含1个或多个完整段落，token数不超过500。

```sql
CREATE TABLE chunks (
    chunk_id BIGSERIAL PRIMARY KEY,
    
    -- 四层定位
    book_id INT NOT NULL,
    chapter_id INT NOT NULL,
    section_id INT NOT NULL,
    chunk_idx INT NOT NULL,                            -- chunk在段落内的索引
    
    -- 内容
    content TEXT NOT NULL,
    content_hash VARCHAR(64),                          -- 用于去重
    
    -- 位置信息
    char_start INT,                                    -- 原文绝对位置
    char_end INT,
    paragraph_indices TEXT,                            -- JSON: [0, 1, 2] 包含的段落索引
    
    -- Token统计
    token_count INT NOT NULL,
    
    -- 语义特征
    keywords TEXT,                                     -- JSON: ["keywords", "list"]
    entities TEXT,                                     -- JSON: NER实体列表
    
    -- RAG相关
    is_vectorized BOOLEAN DEFAULT FALSE,               -- 是否已向量化
    
    -- 缓存相关
    summary_cache TEXT,                                -- 本chunk的摘要缓存
    summary_cache_updated TIMESTAMP,
    
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    
    UNIQUE(section_id, chunk_idx),
    FOREIGN KEY(book_id) REFERENCES books(book_id) ON DELETE CASCADE,
    FOREIGN KEY(chapter_id) REFERENCES chapters(chapter_id) ON DELETE CASCADE,
    FOREIGN KEY(section_id) REFERENCES sections(section_id) ON DELETE CASCADE
);

CREATE INDEX chunks_section_id_idx ON chunks(section_id);
CREATE INDEX chunks_book_id_idx ON chunks(book_id);
CREATE INDEX chunks_is_vectorized_idx ON chunks(is_vectorized);
CREATE INDEX chunks_book_chapter_section_chunk_idx ON chunks(book_id, chapter_id, section_id, chunk_idx);
```

---

### 向量存储：Chunk Vectors（pgvector）

使用PostgreSQL的pgvector扩展存储768维的Embedding向量，用于语义相似度搜索。

```sql
-- 首先安装pgvector扩展（如未安装）
CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE chunk_vectors (
    vector_id BIGSERIAL PRIMARY KEY,
    chunk_id BIGINT NOT NULL UNIQUE,
    
    -- 768维Embedding向量（使用sbert-base-chinese-nli）
    embedding vector(768) NOT NULL,
    
    -- 向量计算时间戳
    created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
    
    FOREIGN KEY(chunk_id) REFERENCES chunks(chunk_id) ON DELETE CASCADE
);

-- 为向量相似度搜索建立IVFFLAT索引
CREATE INDEX chunk_vectors_embedding_idx 
ON chunk_vectors USING ivfflat (embedding vector_cosine_ops)
WITH (lists = 100);

-- 也可以使用HNSW索引（更快，但占用空间更多）
-- CREATE INDEX chunk_vectors_embedding_idx 
-- ON chunk_vectors USING hnsw (embedding vector_cosine_ops)
-- WITH (m = 16, ef_construction = 64);
```

---

## 查询示例

### 1. 获取某本书的所有章节

```sql
SELECT chapter_id, chapter_idx, title, chunks_count, token_count
FROM chapters
WHERE book_id = 1
ORDER BY chapter_idx ASC;
```

### 2. 获取某章的所有段落及其chunks数

```sql
SELECT s.section_id, s.section_idx, s.chunks_count, s.token_count
FROM sections s
WHERE s.book_id = 1 AND s.chapter_id = 5
ORDER BY s.section_idx ASC;
```

### 3. 获取某段的所有chunks

```sql
SELECT chunk_id, chunk_idx, token_count, char_start, char_end
FROM chunks
WHERE section_id = 42
ORDER BY chunk_idx ASC;
```

### 4. 语义相似度检索（top-5）

```sql
SELECT 
    c.chunk_id,
    c.book_id,
    c.chapter_id,
    c.section_id,
    c.chunk_idx,
    c.content,
    1 - (cv.embedding <=> $1::vector) AS similarity_score
FROM chunks c
INNER JOIN chunk_vectors cv ON c.chunk_id = cv.chunk_id
WHERE c.book_id = 1  -- 可选：按书籍过滤
ORDER BY cv.embedding <=> $1::vector  -- cosine distance
LIMIT 5;
```

**参数：**
- `$1`: 查询向量（768维），例如 `embedding([0.5, 0.3, ..., 0.2])`

### 5. 获取chunk及其上下文

```sql
WITH target_chunk AS (
    SELECT chunk_id, section_id, chunk_idx, content
    FROM chunks
    WHERE chunk_id = 123
)
SELECT 
    'context_before' AS type,
    content,
    chunk_idx
FROM chunks
WHERE section_id = (SELECT section_id FROM target_chunk)
  AND chunk_idx < (SELECT chunk_idx FROM target_chunk)
ORDER BY chunk_idx DESC
LIMIT 2

UNION ALL

SELECT 'target', content, chunk_idx FROM target_chunk

UNION ALL

SELECT 
    'context_after' AS type,
    content,
    chunk_idx
FROM chunks
WHERE section_id = (SELECT section_id FROM target_chunk)
  AND chunk_idx > (SELECT chunk_idx FROM target_chunk)
ORDER BY chunk_idx ASC
LIMIT 2;
```

### 6. 统计某本书的Token总数

```sql
SELECT 
    b.book_id,
    b.title,
    SUM(c.token_count) AS total_tokens,
    COUNT(DISTINCT c.chunk_id) AS total_chunks,
    COUNT(DISTINCT c.section_id) AS total_sections
FROM books b
LEFT JOIN chunks c ON b.book_id = c.book_id
WHERE b.book_id = 1
GROUP BY b.book_id, b.title;
```

### 7. 查询某个答案的证据chunks

RAG系统中，当LLM返回答案时，可以查询所有包含答案的chunks：

```sql
SELECT 
    c.chunk_id,
    c.book_id,
    c.chapter_id,
    c.section_id,
    c.content,
    c.char_start,
    c.char_end
FROM chunks c
WHERE c.book_id = 1
  AND c.content ILIKE '%关键词%'
ORDER BY c.chapter_id, c.section_id, c.chunk_idx ASC;
```

---

## 性能优化建议

### 1. 参数化查询

使用参数化查询避免SQL注入，同时允许查询缓存：

```python
# Python示例
cursor.execute(
    "SELECT * FROM chunks WHERE book_id = %s AND chunk_id = %s",
    (book_id, chunk_id)
)
```

### 2. 连接池

对于高并发场景，使用连接池：

```python
from psycopg2 import pool

db_pool = pool.SimpleConnectionPool(5, 20, 
    host="localhost",
    database="reading_system",
    user="postgres",
    password="..."
)
```

### 3. 缓存层（Redis）

- Book级别摘要缓存（TTL: 24小时）
- Chapter级别摘要缓存（TTL: 24小时）
- 最近查询的chunks（TTL: 1小时）
- 向量搜索结果（TTL: 1小时）

```python
# 缓存键设计
f"book:{book_id}:summary"
f"chunk:vectors:{book_id}"
f"section:{section_id}:chunks"
```

### 4. 批量操作

导入chunks时使用批量插入：

```python
# 使用executemany而不是逐条插入
cursor.executemany(
    "INSERT INTO chunks (book_id, chapter_id, section_id, chunk_idx, content, token_count) "
    "VALUES (%s, %s, %s, %s, %s, %s)",
    chunk_data_list
)
```

---

## Spring Boot集成

### 1. JPA实体定义

```java
@Entity
@Table(name = "books")
public class Book {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer bookId;
    
    @Column(nullable = false)
    private String title;
    
    @OneToMany(mappedBy = "book", cascade = CascadeType.ALL)
    private List<Chapter> chapters;
    
    // ... getters/setters
}

@Entity
@Table(name = "chapters")
public class Chapter {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer chapterId;
    
    @ManyToOne
    @JoinColumn(name = "book_id", nullable = false)
    private Book book;
    
    // ... other fields
}

@Entity
@Table(name = "chunks")
public class Chunk {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long chunkId;
    
    @ManyToOne
    @JoinColumn(name = "section_id", nullable = false)
    private Section section;
    
    @Column(columnDefinition = "TEXT")
    private String content;
    
    @Column(name = "token_count")
    private Integer tokenCount;
    
    // ... other fields
}
```

### 2. Repository接口

```java
@Repository
public interface ChunkRepository extends JpaRepository<Chunk, Long> {
    List<Chunk> findBySectionId(Integer sectionId);
    
    @Query("SELECT c FROM Chunk c WHERE c.book.bookId = ?1")
    List<Chunk> findByBookId(Integer bookId);
    
    @Query(value = "SELECT * FROM chunks WHERE book_id = ?1 AND is_vectorized = FALSE", 
           nativeQuery = true)
    List<Chunk> findUnvectorizedChunks(Integer bookId);
}
```

### 3. Service层 - 四层检索接口

```java
@Service
public class ChunkRetrievalService {
    
    @Autowired
    private ChunkRepository chunkRepository;
    
    // 获取书的所有章节
    public List<ChapterDTO> getChapters(Integer bookId) {
        // ...
    }
    
    // 获取章的所有段落
    public List<SectionDTO> getSections(Integer bookId, Integer chapterIdx) {
        // ...
    }
    
    // 获取段的所有chunks
    public List<ChunkDTO> getChunks(Integer bookId, Integer chapterIdx, Integer sectionIdx) {
        // ...
    }
    
    // 获取单个chunk及上下文
    public ChunkContextDTO getChunkContext(Long chunkId, int contextSize) {
        // ...
    }
}
```

---

## 数据导入流程

1. **文本解析** → `TextSplitter.split_book()`
   - 输入：原始TXT文件
   - 输出：Book对象（包含chapters、sections、chunks）

2. **导出为JSON** → `ChunkManager.export_chunks_to_json()`
   - 用于调试和前后端交互

3. **保存到PostgreSQL** → `ChunkManager.save_to_database()`
   - 使用Spring Boot的API或直接SQL

4. **Vectorization** → Embedding模块
   - 对每个chunk计算768维向量
   - 保存到chunk_vectors表
   - 标记is_vectorized = TRUE

5. **RAG就绪**
   - 语义搜索：使用pgvector的ANN
   - 答案定位：使用char_start/char_end
   - 多源展示：查询多个相关chunks的内容

---

## 迁移脚本示例

```bash
#!/bin/bash

# 1. 备份现有数据
pg_dump reading_system > backup_$(date +%Y%m%d).sql

# 2. 运行迁移（使用Flyway或Liquibase）
java -jar schema-migration.jar migrate

# 3. 或者手动执行SQL
psql -h localhost -d reading_system -f schema_v1.sql

# 4. 创建向量索引
psql -h localhost -d reading_system -c \
  "CREATE INDEX chunk_vectors_embedding_idx 
   ON chunk_vectors USING ivfflat (embedding vector_cosine_ops) 
   WITH (lists = 100);"

# 5. 验证
psql -h localhost -d reading_system -c \
  "SELECT COUNT(*) FROM books; 
   SELECT COUNT(*) FROM chunks; 
   SELECT COUNT(*) FROM chunk_vectors;"
```

---

## 维护与监控

### 监控查询

```sql
-- 检查未向量化的chunks
SELECT COUNT(*) FROM chunks WHERE is_vectorized = FALSE;

-- 检查哪些书的chunks不完整
SELECT book_id, COUNT(*) as chunk_count 
FROM chunks 
GROUP BY book_id 
HAVING COUNT(*) < 100;  -- 假设每本书至少100个chunks

-- 索引使用统计
SELECT schemaname, tablename, indexname, idx_scan
FROM pg_stat_user_indexes
WHERE schemaname = 'public'
ORDER BY idx_scan DESC;
```

