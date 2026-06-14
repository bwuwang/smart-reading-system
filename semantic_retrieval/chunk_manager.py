# -*- coding: utf-8 -*-
"""
Chunk管理器 - 处理chunk的序列化、数据库操作、和四层检索

功能：
1. 将分块结果导出为JSON、CSV等格式
2. 与PostgreSQL和向量数据库交互
3. 支持四层检索：书→章→段→chunk
4. 为RAG和语义检索提供接口
"""

import json
import logging
from typing import List, Dict, Optional, Tuple
from datetime import datetime
import hashlib

logger = logging.getLogger(__name__)


class ChunkManager:
    """Chunk管理器"""
    
    def __init__(self, db_connection=None, vector_db_connection=None):
        """
        初始化
        
        Args:
            db_connection: PostgreSQL连接对象
            vector_db_connection: 向量数据库连接（Milvus/Chroma等）
        """
        self.db = db_connection
        self.vector_db = vector_db_connection
    
    def export_chunks_to_json(self, book, output_file: str) -> Dict:
        """
        导出chunk为JSON格式
        
        结构：
        {
          "book_id": 1,
          "title": "...",
          "created_at": "2026-04-03T10:00:00",
          "chapters": [
            {
              "chapter_idx": 0,
              "title": "第一章",
              "sections": [
                {
                  "section_idx": 0,
                  "chunks": [
                    {
                      "chunk_idx": 0,
                      "token_count": 206,
                      "content": "...",
                      "char_start": 0,
                      "char_end": 520,
                      "paragraph_indices": [0, 1, 2]
                    }
                  ]
                }
              ]
            }
          ]
        }
        """
        export_data = {
            "book_id": book.book_id,
            "title": book.title,
            "created_at": datetime.now().isoformat(),
            "chapters": []
        }
        
        for chapter in book.chapters:
            chapter_data = {
                "chapter_idx": chapter.idx,
                "title": chapter.title,
                "char_start": chapter.char_start,
                "char_end": chapter.char_end,
                "sections": []
            }
            
            for section in chapter.sections:
                section_data = {
                    "section_idx": section.idx,
                    "content_preview": section.content[:100],
                    "char_start": section.char_start,
                    "char_end": section.char_end,
                    "chunks": []
                }
                
                for chunk in section.chunks:
                    chunk_data = {
                        "chunk_idx": chunk.metadata.chunk_idx,
                        "token_count": chunk.metadata.token_count,
                        "content": chunk.content,
                        "char_start": chunk.metadata.char_start,
                        "char_end": chunk.metadata.char_end,
                        "paragraph_indices": chunk.metadata.paragraph_indices,
                    }
                    section_data["chunks"].append(chunk_data)
                
                chapter_data["sections"].append(section_data)
            
            export_data["chapters"].append(chapter_data)
        
        # 保存到文件
        with open(output_file, 'w', encoding='utf-8') as f:
            json.dump(export_data, f, ensure_ascii=False, indent=2)
        
        logger.info(f"Chunks exported to {output_file}")
        return export_data
    
    def import_chunks_from_json(self, json_file: str) -> Dict:
        """从JSON导入chunk数据"""
        with open(json_file, 'r', encoding='utf-8') as f:
            data = json.load(f)
        return data
    
    async def save_to_database(self, book, db_session) -> Dict:
        """
        将chunk保存到PostgreSQL
        
        需要的表：
        - books: book_id, title, content_hash, created_at
        - chapters: chapter_id, book_id, chapter_idx, title, content, char_start, char_end
        - sections: section_id, chapter_id, section_idx, content, char_start, char_end
        - chunks: chunk_id, section_id, chunk_idx, content, token_count, char_start, char_end
        - chunk_vectors: chunk_id, embedding (pgvector)
        
        Returns:
            {
              "book_id": 1,
              "chapters_created": 5,
              "sections_created": 23,
              "chunks_created": 87
            }
        """
        if not self.db:
            logger.warning("Database connection not available")
            return {}
        
        # TODO: 实现数据库保存逻辑
        # 这里需要与Spring Boot后端的API配合，或直接使用SQLAlchemy
        logger.info("Database save not implemented yet")
        return {}
    
    def get_chunk_for_rag(self,
                          book_id: int,
                          chapter_idx: int,
                          section_idx: int,
                          chunk_idx: int) -> Optional[str]:
        """
        获取RAG所需的chunk内容（用于上下文）
        
        Args:
            book_id, chapter_idx, section_idx, chunk_idx: 四层索引
            
        Returns:
            chunk内容 或 None
        """
        # TODO: 从数据库查询
        pass
    
    def retrieve_chunks_by_semantic_similarity(self,
                                               query_embedding: List[float],
                                               book_id: Optional[int] = None,
                                               top_k: int = 5) -> List[Dict]:
        """
        根据语义相似度检索chunk（用于RAG的文档检索）
        
        Args:
            query_embedding: 查询的向量表示（768维）
            book_id: 可选的书籍过滤
            top_k: 返回top-k个结果
            
        Returns:
            [
              {
                "chunk_id": 1,
                "book_id": 1,
                "chapter_idx": 0,
                "section_idx": 2,
                "chunk_idx": 3,
                "content": "...",
                "similarity_score": 0.87,
                "char_start": 520,
                "char_end": 1240
              },
              ...
            ]
        """
        if not self.vector_db:
            logger.warning("Vector DB connection not available")
            return []
        
        # TODO: 使用向量数据库进行ANN搜索
        # Milvus: collection.search()
        # Chroma: collection.query()
        
        logger.info(f"Semantic search not implemented yet (top_k={top_k})")
        return []
    
    def get_answer_evidence_locations(self,
                                       chunk_content: str,
                                       answer_text: str) -> List[Dict]:
        """
        定位答案在chunk中的确切位置（用于高亮）
        
        Args:
            chunk_content: chunk的内容
            answer_text: 答案文本
            
        Returns:
            [
              {
                "start_token": 10,
                "end_token": 25,
                "highlighted_sentence": "..." / "...",
                "context_window": "前两个词...答案...后两个词"
              },
              ...
            ]
        """
        # TODO: 实现精确定位逻辑
        # 使用jieba分词后，计算token位置
        # 支持多个匹配位置
        pass
    
    @staticmethod
    def compute_chunk_hash(chunk_content: str) -> str:
        """
        计算chunk内容的哈希值（用于去重和缓存）
        
        Args:
            chunk_content: chunk内容
            
        Returns:
            SHA256哈希值
        """
        return hashlib.sha256(chunk_content.encode('utf-8')).hexdigest()


class FourLevelRetriever:
    """四层检索器 - 支持书、章、段、chunk四层的精确检索和范围查询"""
    
    def __init__(self, db_connection=None):
        self.db = db_connection
    
    async def get_book_summary(self, book_id: int) -> Optional[Dict]:
        """
        获取整本书的摘要和元数据
        
        Returns:
            {
              "book_id": 1,
              "title": "...",
              "chapters_count": 12,
              "sections_count": 87,
              "chunks_count": 342,
              "total_tokens": 145000,
              "created_at": "2026-04-03T10:00:00"
            }
        """
        # TODO: 数据库查询
        pass
    
    async def get_chapter_chunks(self, book_id: int, chapter_idx: int) -> List[Dict]:
        """
        获取某章的所有chunk
        
        Returns:
            [
              {
                "chunk_id": 1,
                "chunk_idx": 0,
                "token_count": 206,
                "content": "...",
                "section_idx": 0
              },
              ...
            ]
        """
        # TODO: 数据库查询
        pass
    
    async def get_section_chunks(self, book_id: int, chapter_idx: int, section_idx: int) -> List[Dict]:
        """
        获取某段的所有chunk
        """
        # TODO: 数据库查询
        pass
    
    async def get_chunk_context(self, book_id: int, chunk_id: int, context_chunks: int = 1) -> Dict:
        """
        获取某个chunk及其上下文
        
        Args:
            book_id, chunk_id: 定位chunk
            context_chunks: 上下文的chunk数（前后各多少个chunk）
            
        Returns:
            {
              "prev_chunks": ["..."],
              "target_chunk": "...",
              "next_chunks": ["..."]
            }
        """
        # TODO: 数据库查询
        pass
    
    async def list_chapters(self, book_id: int) -> List[Dict]:
        """列出某本书的所有章节"""
        # TODO: 数据库查询
        pass
    
    async def list_sections_in_chapter(self, book_id: int, chapter_idx: int) -> List[Dict]:
        """列出某章的所有段落"""
        # TODO: 数据库查询
        pass


if __name__ == "__main__":
    # 测试导出功能
    from text_splitter import TextSplitter
    
    test_text = """
第一章 强磁场突破

2026年3月29日，在中关村论坛年会重大成果专场发布会上，中国科学院电工研究所与物理研究所联合研制的全超导用户磁体，成功实现35.6特斯拉中心磁场。

35.6特斯拉的磁场强度约为地球磁场的七十多万倍，是医院常规核磁共振设备的十倍以上。

此外，这一成果将带动超导产业链发展，包括高温超导材料、超导磁体装备等。
""".strip()
    
    splitter = TextSplitter(max_tokens_per_chunk=200)
    book = splitter.split_book(test_text, title="超导磁体")
    
    manager = ChunkManager()
    manager.export_chunks_to_json(book, "test_chunks.json")
    print("Chunks exported successfully")
