# -*- coding: utf-8 -*-
"""
智能文本分割器 - 实现书-章-段-chunk四层分割逻辑

功能：
1. 根据章节标记（"第X章"、"##"、"====" 等）识别章节边界
2. 根据段落标记（\n\n）识别段落
3. 贪心分chunk：每个chunk包含1个或多个完整段落，token数不超过500
4. 记录原始位置信息（用于后续精确定位和高亮）

Token计数：
- 使用jieba分词，每个词视为1个token
- 数字按位数计数（如"35.6"=2个token）
"""

import re
import logging
from typing import List, Dict, Tuple, Optional
from dataclasses import dataclass, field

# 尝试导入jieba，如果不可用则使用fallback方案
try:
    import jieba
    JIEBA_AVAILABLE = True
except ImportError:
    JIEBA_AVAILABLE = False
    logging.warning("jieba not installed, will use simple tokenization fallback")

logger = logging.getLogger(__name__)


@dataclass
class ChunkMetadata:
    """Chunk的元数据"""
    book_id: int
    chapter_idx: int
    section_idx: int
    chunk_idx: int
    
    # 原始位置信息（用于精确定位和高亮）
    char_start: int          # 原文中的起始字符位置
    char_end: int            # 原文中的结束字符位置
    paragraph_indices: List[int] = field(default_factory=list)  # 包含的段落索引列表
    
    # Token统计
    token_count: int = 0
    
    # 语义特征
    keywords: List[str] = field(default_factory=list)  # 提取的关键词
    entities: List[str] = field(default_factory=list)  # NER实体


@dataclass
class Chunk:
    """文本块数据结构"""
    content: str                    # chunk的实际内容
    metadata: ChunkMetadata         # 元数据
    
    def to_dict(self) -> dict:
        """序列化为字典"""
        return {
            "content": self.content,
            "book_id": self.metadata.book_id,
            "chapter_idx": self.metadata.chapter_idx,
            "section_idx": self.metadata.section_idx,
            "chunk_idx": self.metadata.chunk_idx,
            "char_start": self.metadata.char_start,
            "char_end": self.metadata.char_end,
            "paragraph_indices": self.metadata.paragraph_indices,
            "token_count": self.metadata.token_count,
            "keywords": self.metadata.keywords,
        }


@dataclass
class Section:
    """段落数据结构（第3层：章下的段落）"""
    idx: int
    title: Optional[str]           # 段落标题（如果有的话）
    content: str                   # 段落内容
    char_start: int                # 原文位置
    char_end: int
    chunks: List[Chunk] = field(default_factory=list)  # 该段落包含的chunks


@dataclass
class Chapter:
    """章节数据结构（第2层）"""
    idx: int
    title: str                     # 如 "第一章 强磁场突破"
    content: str                   # 章节完整内容
    char_start: int                # 原文位置
    char_end: int
    sections: List[Section] = field(default_factory=list)  # 该章包含的段落


@dataclass
class Book:
    """书籍数据结构（第1层）"""
    book_id: int
    title: str
    content: str                   # 完整内容
    chapters: List[Chapter] = field(default_factory=list)  # 全书章节


class TextSplitter:
    """智能文本分割器"""
    
    # 章节标记的正则表达式模式（多种格式支持）
    CHAPTER_PATTERNS = [
        r'^第[一二三四五六七八九十百千万0-9]+[章节]',  # 第一章
        r'^\#{1,3}\s+',                                  # # 或 ## 或 ###
        r'^={5,}',                                        # =====
        r'^-{5,}',                                        # -----
    ]
    
    def __init__(self, max_tokens_per_chunk: int = 500, book_id: int = 1):
        """
        初始化分割器
        
        Args:
            max_tokens_per_chunk: 每个chunk的最大token数
            book_id: 书籍ID（用于四层检索）
        """
        self.max_tokens_per_chunk = max_tokens_per_chunk
        self.book_id = book_id
        self.chapter_pattern = re.compile(
            '|'.join(self.CHAPTER_PATTERNS),
            re.MULTILINE
        )
    
    @staticmethod
    def count_tokens(text: str) -> int:
        """
        计算文本的token数
        
        使用jieba分词。每个词计为1个token。
        如果jieba不可用，使用简单分词（按空格和标点符号分割）。
        
        Args:
            text: 输入文本
            
        Returns:
            token数
        """
        # 移除空格和换行符，形成连续文本
        text = text.replace('\n', '').replace('\t', '').strip()
        
        if JIEBA_AVAILABLE:
            # 使用jieba分词
            tokens = list(jieba.cut(text))
            # 过滤纯空格
            tokens = [t for t in tokens if t.strip()]
        else:
            # Fallback: 简单的正则分词
            # 按中文字符、英文单词、数字分割
            tokens = re.findall(r'[\u4e00-\u9fff]+|[a-zA-Z]+|\d+', text)
        
        return len(tokens)
    
    def _extract_chapter_title(self, text: str) -> Optional[str]:
        """从文本开头提取章节标题"""
        match = self.chapter_pattern.search(text)
        if match:
            title_line = text[:match.end()]
            return title_line.strip()
        return None
    
    def split_chapters(self, full_text: str) -> List[Chapter]:
        """
        按章节标记分割文本为多个章节
        
        Args:
            full_text: 完整文本内容
            
        Returns:
            章节列表
        """
        lines = full_text.split('\n')
        chapters = []
        current_chapter_lines = []
        current_chapter_start_idx = 0
        chapter_idx = 0
        char_pos = 0
        chapter_char_start = 0
        
        for line_idx, line in enumerate(lines):
            # 检查是否是章节标记
            if self.chapter_pattern.match(line.strip()) and current_chapter_lines:
                # 保存当前章节
                chapter_content = '\n'.join(current_chapter_lines)
                chapters.append(Chapter(
                    idx=chapter_idx,
                    title=self._extract_chapter_title(chapter_content) or f"Chapter {chapter_idx}",
                    content=chapter_content,
                    char_start=chapter_char_start,
                    char_end=char_pos,
                ))
                
                # 开始新章节
                chapter_idx += 1
                current_chapter_lines = [line]
                chapter_char_start = char_pos
            else:
                current_chapter_lines.append(line)
            
            # 更新字符位置（包含换行符）
            char_pos += len(line) + 1  # +1 for '\n'
        
        # 保存最后一个章节
        if current_chapter_lines:
            chapter_content = '\n'.join(current_chapter_lines)
            chapters.append(Chapter(
                idx=chapter_idx,
                title=self._extract_chapter_title(chapter_content) or f"Chapter {chapter_idx}",
                content=chapter_content,
                char_start=chapter_char_start,
                char_end=char_pos,
            ))
        
        return chapters if chapters else [Chapter(
            idx=0,
            title="Default Chapter",
            content=full_text,
            char_start=0,
            char_end=len(full_text),
        )]
    
    def split_sections(self, chapter_content: str, chapter_char_start: int = 0) -> List[Section]:
        """
        按段落标记（\n\n）分割章节为多个段落
        
        Args:
            chapter_content: 章节内容
            chapter_char_start: 该章在原文中的起始位置
            
        Returns:
            段落列表
        """
        # 用 \n\n 分割，保留分割符信息
        paragraphs = chapter_content.split('\n\n')
        
        sections = []
        section_idx = 0
        char_pos = chapter_char_start
        
        for para in paragraphs:
            if not para.strip():
                # 跳过空段落
                char_pos += len(para) + 2  # +2 for '\n\n'
                continue
            
            section = Section(
                idx=section_idx,
                title=None,  # 暂时没有段落标题，后续可提取
                content=para.strip(),
                char_start=char_pos,
                char_end=char_pos + len(para),
            )
            sections.append(section)
            section_idx += 1
            char_pos += len(para) + 2  # +2 for '\n\n'
        
        return sections if sections else []
    
    def split_chunks(self, 
                     sections: List[Section], 
                     chapter_idx: int,
                     section_idx_offset: int = 0) -> List[Chunk]:
        """
        贪心分chunk：每个chunk包含1个或多个完整段落，token数不超过500
        
        Args:
            sections: 段落列表
            chapter_idx: 章节索引
            section_idx_offset: 段落索引偏移
            
        Returns:
            chunk列表
        """
        chunks = []
        chunk_idx = 0
        i = 0
        
        while i < len(sections):
            # 贪心：从当前段落开始，逐个添加段落直到超过token限制
            chunk_sections = []
            chunk_tokens = 0
            chunk_char_start = sections[i].char_start
            
            while i < len(sections):
                section = sections[i]
                section_tokens = self.count_tokens(section.content)
                
                # 检查是否可以添加这个段落
                if chunk_tokens + section_tokens <= self.max_tokens_per_chunk or not chunk_sections:
                    # 即使超过限制，也要至少包含一个段落
                    chunk_sections.append(section)
                    chunk_tokens += section_tokens
                    i += 1
                else:
                    # 不能再添加了，结束这个chunk
                    break
            
            # 组合chunk内容
            chunk_content = '\n\n'.join([s.content for s in chunk_sections])
            
            # 记录段落索引
            paragraph_indices = [section_idx_offset + s.idx for s in chunk_sections]
            
            # 创建chunk元数据
            chunk_char_end = chunk_sections[-1].char_end
            metadata = ChunkMetadata(
                book_id=self.book_id,
                chapter_idx=chapter_idx,
                section_idx=section_idx_offset + chunk_sections[0].idx,  # 以第一个段落的索引为代表
                chunk_idx=chunk_idx,
                char_start=chunk_char_start,
                char_end=chunk_char_end,
                paragraph_indices=paragraph_indices,
                token_count=chunk_tokens,
            )
            
            chunk = Chunk(content=chunk_content, metadata=metadata)
            chunks.append(chunk)
            chunk_idx += 1
            
            # 更新sections的chunks引用
            for section in chunk_sections:
                section.chunks.append(chunk)
        
        return chunks
    
    def split_book(self, full_text: str, title: str = "Untitled") -> Book:
        """
        完整的四层分割流程：书 → 章 → 段 → chunk
        
        Args:
            full_text: 完整文本
            title: 书籍标题
            
        Returns:
            Book对象（包含完整的层级结构）
        """
        # 第1层：分章
        chapters = self.split_chapters(full_text)
        
        # 第2-4层：对每个章进行分段和分chunk
        for chapter in chapters:
            # 第2层：分段
            sections = self.split_sections(chapter.content, chapter.char_start)
            
            # 第3-4层：分chunk
            chunks = self.split_chunks(sections, chapter.idx)
            
            # 关联数据结构
            chapter.sections = sections
        
        # 创建Book对象
        book = Book(
            book_id=self.book_id,
            title=title,
            content=full_text,
            chapters=chapters,
        )
        
        return book
    
    def get_chunk_statistics(self, book: Book) -> Dict:
        """获取分块统计信息"""
        total_tokens = 0
        total_chunks = 0
        chunk_tokens_dist = []
        
        for chapter in book.chapters:
            for section in chapter.sections:
                for chunk in section.chunks:
                    total_tokens += chunk.metadata.token_count
                    total_chunks += 1
                    chunk_tokens_dist.append(chunk.metadata.token_count)
        
        return {
            "total_chapters": len(book.chapters),
            "total_sections": sum(len(ch.sections) for ch in book.chapters),
            "total_chunks": total_chunks,
            "total_tokens": total_tokens,
            "avg_tokens_per_chunk": total_tokens / max(total_chunks, 1),
            "min_chunk_tokens": min(chunk_tokens_dist) if chunk_tokens_dist else 0,
            "max_chunk_tokens": max(chunk_tokens_dist) if chunk_tokens_dist else 0,
        }


if __name__ == "__main__":
    # 简单测试
    import json
    
    test_text = """
第一章 强磁场突破

2026年3月29日，在中关村论坛年会重大成果专场发布会上，中国科学院电工研究所与物理研究所联合研制的全超导用户磁体，成功实现35.6特斯拉中心磁场，打破全球超导磁体磁场强度世界纪录，标志着我国在高温超导应用领域取得重大突破。

35.6特斯拉的磁场强度约为地球磁场的七十多万倍，是医院常规核磁共振设备的十倍以上，也超过了全球多数实验室32特斯拉左右的常规强磁场水平。该磁体采用第二代高温超导带材，磁场均匀度达到10的负6次方级别，稳定运行时间超过1000小时，具备面向科研用户的长期开放能力。

本次突破背后涉及四项关键技术：一是超导材料极限突破，自主研发高温超导带材，在低温条件下具备高临界电流密度；二是复杂结构设计，通过多层线圈与预应力技术提高强磁场下稳定性；三是超超低温精确控制，结合液氦制冷和温控算法实现温度均匀与能耗优化；四是智能安全防护，采用多级保护电路和失超预测机制保障装置安全。

强磁场装置可在多个前沿方向提供实验条件：在物质科学中支撑高温超导机理、拓扑量子材料和磁性相变研究；在生命科学中提升核磁共振分辨率，支持大尺寸蛋白复合体结构解析；在核聚变方向中提升托卡马克等装置的磁约束能力和等离子体稳定性。

此外，这一成果将带动超导产业链发展，包括高温超导材料、超导磁体装备、检测与运维服务等。相关团队表示，下一步将继续冲击40特斯拉以上全超导磁体，保持该方向的国际领先优势，并为基础研究和高端产业提供支撑。
""".strip()
    
    splitter = TextSplitter(max_tokens_per_chunk=300)
    book = splitter.split_book(test_text, title="超导磁体突破")
    
    # 打印统计信息
    stats = splitter.get_chunk_statistics(book)
    print(json.dumps(stats, ensure_ascii=False, indent=2))
    
    # 打印chunk详情
    print("\n=== Chunk Details ===")
    for ch_idx, chapter in enumerate(book.chapters):
        print(f"\nChapter {ch_idx}: {chapter.title}")
        for sec_idx, section in enumerate(chapter.sections):
            print(f"  Section {sec_idx}: {section.content[:50]}...")
            for chunk_idx, chunk in enumerate(section.chunks):
                print(f"    Chunk {chunk_idx}: {chunk.metadata.token_count} tokens")
                print(f"      Content preview: {chunk.content[:80]}...")
