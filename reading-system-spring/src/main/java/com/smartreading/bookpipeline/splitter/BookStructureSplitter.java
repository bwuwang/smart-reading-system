package com.smartreading.bookpipeline.splitter;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class BookStructureSplitter {

    private static final Pattern CHAPTER_LINE_PATTERN = Pattern.compile(
            "^(第[0-9一二三四五六七八九十百千万零两〇]+[章节卷篇].*|#{1,3}\\s+.+|[=\\-]{5,})$"
    );
    private static final Pattern PARAGRAPH_PATTERN = Pattern.compile("(?s)(.+?)(?:\\R\\s*\\R|\\z)");
    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{IsHan}]|[A-Za-z0-9]+");
    private static final Pattern SEPARATOR_LINE_PATTERN = Pattern.compile("^[=\\-]{5,}$");
    private static final String SENTENCE_END_CHARS = "。！？!?；;….．";
    private static final String CLOSING_QUOTE_CHARS = "”’」』》】）)]\"'";

    public List<SplitChapter> splitChapters(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }

        List<LineSpan> lines = splitLines(text);
        List<Integer> headingLines = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String trimmed = lines.get(i).content().trim();
            if (!trimmed.isEmpty() && CHAPTER_LINE_PATTERN.matcher(trimmed).matches()) {
                headingLines.add(i);
            }
        }

        if (headingLines.isEmpty()) {
            return fallbackByLength(text, 12000);
        }

        List<SplitChapter> chapters = new ArrayList<>();
        int chapterNo = 1;

        int firstHeadingLine = headingLines.get(0);
        if (firstHeadingLine > 0) {
            SplitChapter prefix = buildChapter(text, 0, lines.get(firstHeadingLine).startOffset(), chapterNo, "前言");
            if (prefix != null) {
                chapters.add(prefix);
                chapterNo++;
            }
        }

        for (int i = 0; i < headingLines.size(); i++) {
            int startLine = headingLines.get(i);
            int startOffset = lines.get(startLine).startOffset();
            int endOffset = (i + 1 < headingLines.size())
                    ? lines.get(headingLines.get(i + 1)).startOffset()
                    : text.length();

            String title = sanitizeTitle(lines.get(startLine).content().trim(), chapterNo);
            SplitChapter chapter = buildChapter(text, startOffset, endOffset, chapterNo, title);
            if (chapter != null) {
                chapters.add(chapter);
                chapterNo++;
            }
        }

        if (chapters.isEmpty()) {
            return fallbackByLength(text, 12000);
        }
        return chapters;
    }

    public List<SplitChunk> splitChunks(SplitChapter chapter, int maxTokensPerChunk, int overlapTokens) {
        if (chapter == null || chapter.content() == null || chapter.content().isBlank()) {
            return List.of();
        }

        int effectiveMaxTokens = Math.max(maxTokensPerChunk, 1);
        int effectiveOverlapTokens = Math.max(overlapTokens, 0);
        List<SentenceSpan> sentences = collectSentences(chapter);
        if (sentences.isEmpty()) {
            return List.of();
        }

        List<SplitChunk> chunks = new ArrayList<>();
        int index = 0;
        int chunkNo = 1;

        while (index < sentences.size()) {
            int start = index;
            int tokenSum = 0;
            int end = start;

            while (end < sentences.size()) {
                int nextTokens = sentences.get(end).tokenCount();
                if (tokenSum + nextTokens <= effectiveMaxTokens || end == start) {
                    tokenSum += nextTokens;
                    end++;
                } else {
                    break;
                }
            }

            SentenceSpan first = sentences.get(start);
            SentenceSpan last = sentences.get(end - 1);
            String chunkContent = chapter.content().substring(first.localStart(), last.localEnd());
            int chunkStart = chapter.charStart() + first.localStart();
            int chunkEnd = chapter.charStart() + last.localEnd();
            String normalizedChunkContent = chunkContent.strip();

            chunks.add(new SplitChunk(
                    chunkNo,
                    normalizedChunkContent,
                    Math.max(estimateTokens(normalizedChunkContent), 1),
                    chunkStart,
                    chunkEnd,
                    sha256(normalizedChunkContent)
            ));
            chunkNo++;

            int nextStart = end;
            int overlapTokenSum = 0;
            while (nextStart > start + 1 && overlapTokenSum < effectiveOverlapTokens) {
                nextStart--;
                overlapTokenSum += sentences.get(nextStart).tokenCount();
            }
            if (nextStart <= start) {
                nextStart = end;
            }
            index = nextStart;
        }

        return chunks;
    }

    public List<SplitRetrievalChunk> splitRetrievalChunks(SplitChunk parentChunk,
                                                          int maxTokensPerChunk,
                                                          int overlapTokens,
                                                          int minSentencesPerChunk) {
        if (parentChunk == null || parentChunk.content() == null || parentChunk.content().isBlank()) {
            return List.of();
        }

        int effectiveMaxTokens = Math.max(maxTokensPerChunk, 1);
        int effectiveOverlapTokens = Math.max(overlapTokens, 0);
        int effectiveMinSentences = Math.max(minSentencesPerChunk, 2);
        String content = parentChunk.content();
        List<SentenceSpan> sentences = collectSentences(content);
        if (sentences.isEmpty()) {
            return List.of();
        }

        List<SplitRetrievalChunk> result = new ArrayList<>();
        int index = 0;
        int subchunkNo = 1;
        while (index < sentences.size()) {
            int start = index;
            int end = start;
            int tokenSum = 0;

            int requiredEnd = Math.min(sentences.size(), start + effectiveMinSentences);
            while (end < requiredEnd) {
                tokenSum += sentences.get(end).tokenCount();
                end++;
            }
            while (end < sentences.size()) {
                int nextTokens = sentences.get(end).tokenCount();
                if (tokenSum + nextTokens <= effectiveMaxTokens) {
                    tokenSum += nextTokens;
                    end++;
                } else {
                    break;
                }
            }

            SentenceSpan first = sentences.get(start);
            SentenceSpan last = sentences.get(end - 1);
            String subContent = content.substring(first.localStart(), last.localEnd()).strip();
            int charStart = parentChunk.charStart() + first.localStart();
            int charEnd = parentChunk.charStart() + last.localEnd();

            result.add(new SplitRetrievalChunk(
                    subchunkNo,
                    subContent,
                    Math.max(estimateTokens(subContent), 1),
                    charStart,
                    charEnd
            ));
            subchunkNo++;

            int nextStart = end;
            int overlapTokenSum = 0;
            while (nextStart > start + 1 && overlapTokenSum < effectiveOverlapTokens) {
                nextStart--;
                overlapTokenSum += sentences.get(nextStart).tokenCount();
            }
            if (nextStart <= start) {
                nextStart = end;
            }
            index = nextStart;
        }
        return result;
    }

    public int estimateTokens(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        Matcher matcher = TOKEN_PATTERN.matcher(text);
        int count = 0;
        while (matcher.find()) {
            count++;
        }
        return count;
    }

    private List<ParagraphSpan> collectParagraphs(SplitChapter chapter) {
        return collectParagraphs(chapter.content());
    }

    private List<ParagraphSpan> collectParagraphs(String text) {
        List<ParagraphSpan> spans = new ArrayList<>();
        Matcher matcher = PARAGRAPH_PATTERN.matcher(text);

        while (matcher.find()) {
            int rawStart = matcher.start(1);
            int rawEnd = matcher.end(1);
            if (rawStart >= rawEnd) {
                continue;
            }
            Range trimmed = trimRange(text, rawStart, rawEnd);
            if (trimmed == null) {
                continue;
            }
            String paragraph = text.substring(trimmed.start(), trimmed.end());
            int tokenCount = Math.max(estimateTokens(paragraph), 1);
            spans.add(new ParagraphSpan(trimmed.start(), trimmed.end(), tokenCount));
        }

        if (spans.isEmpty()) {
            Range trimmed = trimRange(text, 0, text.length());
            if (trimmed != null) {
                spans.add(new ParagraphSpan(
                        trimmed.start(),
                        trimmed.end(),
                        Math.max(estimateTokens(text.substring(trimmed.start(), trimmed.end())), 1)
                ));
            }
        }

        return spans;
    }

    private List<SentenceSpan> collectSentences(SplitChapter chapter) {
        return collectSentences(chapter.content());
    }

    private List<SentenceSpan> collectSentences(String text) {
        List<SentenceSpan> spans = new ArrayList<>();
        for (ParagraphSpan paragraph : collectParagraphs(text)) {
            appendSentenceSpans(text, paragraph.localStart(), paragraph.localEnd(), spans);
        }

        if (spans.isEmpty()) {
            Range trimmed = trimRange(text, 0, text.length());
            if (trimmed != null) {
                String content = text.substring(trimmed.start(), trimmed.end());
                spans.add(new SentenceSpan(trimmed.start(), trimmed.end(), Math.max(estimateTokens(content), 1)));
            }
        }

        return spans;
    }

    private void appendSentenceSpans(String text, int start, int end, List<SentenceSpan> spans) {
        int sentenceStart = -1;
        int i = start;
        while (i < end) {
            char current = text.charAt(i);
            if (sentenceStart < 0) {
                if (Character.isWhitespace(current)) {
                    i++;
                    continue;
                }
                sentenceStart = i;
            }

            if (isSentenceEnd(current)) {
                int sentenceEnd = i + 1;
                while (sentenceEnd < end && isSentenceEnd(text.charAt(sentenceEnd))) {
                    sentenceEnd++;
                }
                while (sentenceEnd < end && isClosingQuote(text.charAt(sentenceEnd))) {
                    sentenceEnd++;
                }
                addSentenceSpan(text, sentenceStart, sentenceEnd, spans);
                sentenceStart = -1;
                i = sentenceEnd;
            } else {
                i++;
            }
        }

        if (sentenceStart >= 0) {
            addSentenceSpan(text, sentenceStart, end, spans);
        }
    }

    private void addSentenceSpan(String text, int start, int end, List<SentenceSpan> spans) {
        Range trimmed = trimRange(text, start, end);
        if (trimmed == null) {
            return;
        }
        String sentence = text.substring(trimmed.start(), trimmed.end());
        spans.add(new SentenceSpan(
                trimmed.start(),
                trimmed.end(),
                Math.max(estimateTokens(sentence), 1)
        ));
    }

    private boolean isSentenceEnd(char value) {
        return SENTENCE_END_CHARS.indexOf(value) >= 0;
    }

    private boolean isClosingQuote(char value) {
        return CLOSING_QUOTE_CHARS.indexOf(value) >= 0;
    }

    private List<SplitChapter> fallbackByLength(String text, int chapterSize) {
        List<SplitChapter> chapters = new ArrayList<>();
        int chapterNo = 1;
        int cursor = 0;

        while (cursor < text.length()) {
            int end = Math.min(text.length(), cursor + chapterSize);
            if (end < text.length()) {
                int breakPos = text.lastIndexOf('\n', end);
                if (breakPos > cursor + chapterSize / 2) {
                    end = breakPos;
                }
            }
            if (end <= cursor) {
                end = Math.min(text.length(), cursor + chapterSize);
            }

            SplitChapter chapter = buildChapter(
                    text,
                    cursor,
                    end,
                    chapterNo,
                    "第" + chapterNo + "章"
            );
            if (chapter != null) {
                chapters.add(chapter);
                chapterNo++;
            }
            cursor = end;
        }
        return chapters;
    }

    private SplitChapter buildChapter(String text, int rawStart, int rawEnd, int chapterNo, String title) {
        Range trimmed = trimRange(text, rawStart, rawEnd);
        if (trimmed == null) {
            return null;
        }
        String content = text.substring(trimmed.start(), trimmed.end());
        return new SplitChapter(
                chapterNo,
                sanitizeTitle(title, chapterNo),
                content,
                trimmed.start(),
                trimmed.end()
        );
    }

    private String sanitizeTitle(String title, int chapterNo) {
        if (title == null) {
            return "第" + chapterNo + "章";
        }
        String normalized = title.replaceAll("\\s+", " ").trim();
        if (normalized.isEmpty() || SEPARATOR_LINE_PATTERN.matcher(normalized).matches()) {
            return "第" + chapterNo + "章";
        }
        return normalized.length() > 255 ? normalized.substring(0, 255) : normalized;
    }

    private Range trimRange(String text, int start, int end) {
        int left = start;
        int right = end;
        while (left < right && Character.isWhitespace(text.charAt(left))) {
            left++;
        }
        while (right > left && Character.isWhitespace(text.charAt(right - 1))) {
            right--;
        }
        if (left >= right) {
            return null;
        }
        return new Range(left, right);
    }

    private List<LineSpan> splitLines(String text) {
        List<LineSpan> lines = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                String line = text.substring(start, i);
                if (line.endsWith("\r")) {
                    line = line.substring(0, line.length() - 1);
                }
                lines.add(new LineSpan(start, i + 1, line));
                start = i + 1;
            }
        }
        if (start < text.length()) {
            lines.add(new LineSpan(start, text.length(), text.substring(start)));
        }
        if (lines.isEmpty()) {
            lines.add(new LineSpan(0, text.length(), text));
        }
        return lines;
    }

    private String sha256(String content) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest(content.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }

    private record LineSpan(int startOffset, int endOffset, String content) {
    }

    private record ParagraphSpan(int localStart, int localEnd, int tokenCount) {
    }

    private record SentenceSpan(int localStart, int localEnd, int tokenCount) {
    }

    private record Range(int start, int end) {
    }

    public record SplitChapter(int chapterNo, String chapterTitle, String content, int charStart, int charEnd) {
    }

    public record SplitChunk(int chunkNo, String content, int tokenCount, int charStart, int charEnd, String chunkHash) {
    }

    public record SplitRetrievalChunk(int subchunkNo, String content, int tokenCount, int charStart, int charEnd) {
    }
}
