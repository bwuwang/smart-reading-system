"""Input optimization methods for long-text summarization.

LtoG is implemented as local-to-global block filtering.
TRMMA is implemented as a TextRank-style multi-factor key sentence selector.
"""

from __future__ import annotations

from dataclasses import dataclass
from typing import List, Sequence

from summary_pipeline.text_utils import (
    cosine_counter,
    count_tokens,
    normalize_text,
    split_sentences,
    term_counter,
    top_terms,
)


@dataclass
class BlockCandidate:
    index: int
    text: str
    title: str = ""
    token_count: int = 0
    score: float = 0.0


class LtoGBlockSelector:
    """Local-to-global block selector.

    It scores each block by global topic similarity, local keyword density,
    position prior, and usable length. It returns blocks in their original
    order so downstream generation remains coherent.
    """

    def __init__(
        self,
        max_blocks: int = 12,
        max_tokens: int = 720,
        global_weight: float = 0.55,
        local_weight: float = 0.20,
        position_weight: float = 0.15,
        length_weight: float = 0.10,
        diversity_penalty: float = 0.22,
        coverage_bonus: float = 0.28,
    ) -> None:
        self.max_blocks = max_blocks
        self.max_tokens = max_tokens
        self.global_weight = global_weight
        self.local_weight = local_weight
        self.position_weight = position_weight
        self.length_weight = length_weight
        self.diversity_penalty = diversity_penalty
        self.coverage_bonus = coverage_bonus

    def select(self, blocks: Sequence[BlockCandidate]) -> List[BlockCandidate]:
        normalized = [
            BlockCandidate(
                index=item.index,
                text=normalize_text(item.text),
                title=item.title,
                token_count=item.token_count or count_tokens(item.text),
            )
            for item in blocks
            if normalize_text(item.text)
        ]
        if not normalized:
            return []

        global_counter = term_counter("\n".join(item.text for item in normalized))
        important_terms = top_terms([item.text for item in normalized], top_k=32)
        total_blocks = max(len(normalized), 1)
        scored: List[BlockCandidate] = []

        for rank, item in enumerate(normalized):
            local_counter = term_counter(item.text)
            global_score = cosine_counter(local_counter, global_counter)
            if local_counter:
                keyword_hits = sum(local_counter.get(token, 0) for token in important_terms)
                local_score = keyword_hits / max(sum(local_counter.values()), 1)
            else:
                local_score = 0.0
            position_score = 1.0 - (rank / total_blocks) * 0.35
            length_score = min(item.token_count / max(self.max_tokens, 1), 1.0)
            item.score = (
                self.global_weight * global_score
                + self.local_weight * local_score
                + self.position_weight * position_score
                + self.length_weight * length_score
            )
            scored.append(item)

        ranked = sorted(scored, key=lambda item: item.score, reverse=True)
        selected: List[BlockCandidate] = []
        token_sum = 0
        selected_term_bag = {}
        selected_counters = []
        remaining = list(ranked)
        while remaining and len(selected) < self.max_blocks:
            best = None
            best_counter = None
            best_score = -10**9
            for item in remaining:
                if selected and token_sum + item.token_count > self.max_tokens:
                    continue
                item_counter = term_counter(item.text)
                max_similarity = 0.0
                if selected_counters:
                    max_similarity = max(cosine_counter(item_counter, counter) for counter in selected_counters)
                novel_terms = sum(1 for term in item_counter.keys() if term not in selected_term_bag)
                coverage = novel_terms / max(len(item_counter), 1)
                adjusted = item.score + self.coverage_bonus * coverage - self.diversity_penalty * max_similarity
                if adjusted > best_score:
                    best = item
                    best_counter = item_counter
                    best_score = adjusted
            if best is None:
                break
            best.score = best_score
            selected.append(best)
            token_sum += best.token_count
            selected_counters.append(best_counter or term_counter(best.text))
            for term, freq in (best_counter or {}).items():
                selected_term_bag[term] = selected_term_bag.get(term, 0) + freq
            remaining = [item for item in remaining if item.index != best.index]

        if not selected:
            selected = ranked[:1]
        return sorted(selected, key=lambda item: item.index)


class TRMMAKeySentenceSelector:
    """TextRank-style multi-factor key sentence selector."""

    def __init__(
        self,
        max_tokens: int = 720,
        max_sentences: int = 24,
        damping: float = 0.85,
        iterations: int = 24,
        title_weight: float = 0.12,
        position_weight: float = 0.10,
    ) -> None:
        self.max_tokens = max_tokens
        self.max_sentences = max_sentences
        self.damping = damping
        self.iterations = iterations
        self.title_weight = title_weight
        self.position_weight = position_weight

    def select(self, text: str, title: str = "") -> str:
        sentences = split_sentences(text)
        if not sentences:
            return ""
        if len(sentences) == 1:
            return normalize_text(sentences[0])

        counters = [term_counter(sentence) for sentence in sentences]
        title_counter = term_counter(title)
        size = len(sentences)
        graph = [[0.0 for _ in range(size)] for _ in range(size)]
        for i in range(size):
            for j in range(i + 1, size):
                sim = cosine_counter(counters[i], counters[j])
                graph[i][j] = sim
                graph[j][i] = sim

        scores = [1.0 / size for _ in range(size)]
        for _ in range(self.iterations):
            next_scores = [(1.0 - self.damping) / size for _ in range(size)]
            for i in range(size):
                outgoing = sum(graph[i])
                if outgoing <= 0:
                    continue
                for j in range(size):
                    if graph[i][j] > 0:
                        next_scores[j] += self.damping * scores[i] * graph[i][j] / outgoing
            scores = next_scores

        adjusted = []
        for index, score in enumerate(scores):
            title_score = cosine_counter(counters[index], title_counter) if title_counter else 0.0
            position_score = 1.0 - (index / max(size - 1, 1)) * 0.35
            adjusted_score = score + self.title_weight * title_score + self.position_weight * position_score
            adjusted.append((index, sentences[index], adjusted_score, max(count_tokens(sentences[index]), 1)))

        ranked = sorted(adjusted, key=lambda item: item[2], reverse=True)
        selected = []
        total_tokens = 0
        for item in ranked:
            if len(selected) >= self.max_sentences:
                break
            if selected and total_tokens + item[3] > self.max_tokens:
                continue
            selected.append(item)
            total_tokens += item[3]

        if not selected:
            selected = ranked[:1]
        selected.sort(key=lambda item: item[0])
        return normalize_text("".join(item[1] for item in selected))
