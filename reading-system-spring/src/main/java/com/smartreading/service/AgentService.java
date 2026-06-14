package com.smartreading.service;

import com.smartreading.bookpipeline.repository.ChunkVectorRepository;
import com.smartreading.bookpipeline.repository.ChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkRepository;
import com.smartreading.bookpipeline.repository.RetrievalChunkVectorRepository;
import com.smartreading.bookpipeline.service.ChunkEmbeddingService;
import com.smartreading.entity.BookEntity;
import com.smartreading.repository.BookRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class AgentService {

    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 20;
    private static final int MAX_RECALL_TOP_K = 80;
    private static final int MIN_QA_RECALL_TOP_K = 20;
    private static final int DEFAULT_SNIPPET_LENGTH = 220;
    private static final double MIN_SEMANTIC_SCORE = 0.12;
    private static final int MIN_RERANK_POOL = 20;
    private static final int MAX_RERANK_POOL = 40;
    private static final int QA_MAX_RERANK_POOL = 80;
    private static final String MODULE_SEMANTIC = "semantic_retrieval";
    private static final String MODULE_SUMMARY = "summary";
    private static final String MODULE_QA = "qa";
    private static final String MODULE_UNKNOWN = "unknown";

    @Value("${semantic.retrieval.recall-multiplier:2}")
    private int recallMultiplier;

    @Value("${semantic.retrieval.rrf-k:60}")
    private int rrfK;

    @Value("${semantic.retrieval.rerank-candidate-limit:30}")
    private int rerankCandidateLimit;

    @Value("${semantic.retrieval.exact-hit-bonus:0.05}")
    private double exactHitBonus;
    @Value("${qa.verification.enabled:false}")
    private boolean qaVerificationEnabled;
    @Value("${qa.verification.top-k:20}")
    private int qaVerificationTopK;
    @Value("${qa.verification.pass-threshold:0.18}")
    private double qaVerificationPassThreshold;
    @Value("${qa.verification.fail-threshold:-0.10}")
    private double qaVerificationFailThreshold;
    @Value("${qa.verification.boost:0.08}")
    private double qaVerificationBoost;
    @Value("${qa.verification.penalty:0.16}")
    private double qaVerificationPenalty;

    private final BookRepository bookRepository;
    private final ChunkRepository chunkRepository;
    private final ChunkVectorRepository chunkVectorRepository;
    private final RetrievalChunkRepository retrievalChunkRepository;
    private final RetrievalChunkVectorRepository retrievalChunkVectorRepository;
    private final ChunkEmbeddingService chunkEmbeddingService;
    private final RagQaService ragQaService;

    public AgentService(BookRepository bookRepository,
                        ChunkRepository chunkRepository,
                        ChunkVectorRepository chunkVectorRepository,
                        RetrievalChunkRepository retrievalChunkRepository,
                        RetrievalChunkVectorRepository retrievalChunkVectorRepository,
                        ChunkEmbeddingService chunkEmbeddingService,
                        RagQaService ragQaService) {
        this.bookRepository = bookRepository;
        this.chunkRepository = chunkRepository;
        this.chunkVectorRepository = chunkVectorRepository;
        this.retrievalChunkRepository = retrievalChunkRepository;
        this.retrievalChunkVectorRepository = retrievalChunkVectorRepository;
        this.chunkEmbeddingService = chunkEmbeddingService;
        this.ragQaService = ragQaService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> chat(Long userId, Long bookId, String message, String requestedModule, Integer topK) {
        return chat(userId, bookId, message, requestedModule, topK, null);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> chat(Long userId,
                                    Long bookId,
                                    String message,
                                    String requestedModule,
                                    Integer topK,
                                    Boolean qaVerificationOverride) {
        if (userId == null) {
            throw new IllegalArgumentException("请先登录");
        }
        if (bookId == null || bookId <= 0) {
            throw new IllegalArgumentException("book_id 无效");
        }
        if (message == null || message.isBlank()) {
            throw new IllegalArgumentException("请输入检索内容");
        }
        BookEntity book = bookRepository.findByIdAndUser_Id(bookId, userId).orElse(null);
        if (book == null) {
            throw new IllegalArgumentException("该书籍不存在或无访问权限");
        }

        String resolvedModule = normalizeModule(requestedModule);
        int resolvedTopK = normalizeTopK(topK);
        boolean verificationEnabledForRequest = resolveQaVerificationEnabled(resolvedModule, qaVerificationOverride);

        if (!MODULE_SEMANTIC.equals(resolvedModule) && !MODULE_QA.equals(resolvedModule)) {
            return buildUnsupportedModuleResponse(requestedModule, resolvedModule);
        }
        if (false && !"READY".equalsIgnoreCase(String.valueOf(book.getRetrievalIndexStatus()))) {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("agent", "reader-agent-v1");
            data.put("requested_module", requestedModule == null ? "" : requestedModule);
            data.put("resolved_module", resolvedModule);
            data.put("book_id", bookId);
            data.put("query", message);
            data.put("retrieval_index_status", book.getRetrievalIndexStatus());
            data.put("retrieval_index_message", book.getRetrievalIndexMessage());
            data.put("results", List.of());
            data.put("input_examples", MODULE_QA.equals(resolvedModule) ? qaInputExamples() : semanticInputExamples());
            data.put("message", "正在构建检索索引，完成后可进行检索或问答。");
            return data;
        }

        QaQueryPlan qaPlan = MODULE_QA.equals(resolvedModule) ? planQaQuery(message) : QaQueryPlan.empty(message);
        List<String> semanticTerms = extractSearchTerms(message);
        List<String> keywordTerms = MODULE_QA.equals(resolvedModule) ? buildQaKeywordTerms(qaPlan) : semanticTerms;
        List<String> rerankTerms = MODULE_QA.equals(resolvedModule) ? buildQaRerankTerms(qaPlan) : semanticTerms;
        int recallTopK = Math.max(resolvedTopK, resolvedTopK * Math.max(recallMultiplier, 1));
        if (MODULE_QA.equals(resolvedModule)) {
            recallTopK = Math.max(recallTopK, MIN_QA_RECALL_TOP_K);
        }
        recallTopK = Math.min(recallTopK, MAX_RECALL_TOP_K);
        int resolvedRrfK = Math.max(rrfK, 1);

        ChunkEmbeddingService.EmbeddingVector queryEmbedding = chunkEmbeddingService.embed(message);
        String vectorLiteral = toVectorLiteral(queryEmbedding.values());
        boolean useRetrievalLayer = retrievalChunkVectorRepository.countByBookId(bookId) > 0;
        List<Object[]> semanticRows = useRetrievalLayer
                ? retrievalChunkVectorRepository.semanticSearchByBookId(
                bookId,
                vectorLiteral,
                recallTopK,
                DEFAULT_SNIPPET_LENGTH
        )
                : chunkVectorRepository.semanticSearchByBookId(
                bookId,
                vectorLiteral,
                recallTopK,
                DEFAULT_SNIPPET_LENGTH
        );

        Map<Long, CandidateHit> candidateMap = new LinkedHashMap<>();
        mergeSemanticRows(candidateMap, semanticRows, useRetrievalLayer);
        if (MODULE_QA.equals(resolvedModule)) {
            mergeQaSemanticExpansionRows(candidateMap, bookId, qaPlan, recallTopK, useRetrievalLayer);
        }
        mergeKeywordRows(candidateMap, bookId, message, keywordTerms, recallTopK, useRetrievalLayer, !MODULE_QA.equals(resolvedModule));
        if (MODULE_QA.equals(resolvedModule)) {
            mergeQaCoOccurrenceRows(candidateMap, bookId, qaPlan, recallTopK, useRetrievalLayer);
        }

        List<CandidateHit> mergedCandidates = candidateMap.values().stream()
                .peek(hit -> {
                    double score = reciprocalRankScore(hit.semanticRank(), resolvedRrfK)
                            + reciprocalRankScore(hit.bm25Rank(), resolvedRrfK);
                    hit.setRrfScore(score);
                })
                .sorted(Comparator.comparingDouble(CandidateHit::rrfScore).reversed())
                .toList();

        int rerankPoolMax = MODULE_QA.equals(resolvedModule) ? QA_MAX_RERANK_POOL : MAX_RERANK_POOL;
        int rerankPoolLimit = Math.min(
                Math.max(Math.max(resolvedTopK * 6, MIN_RERANK_POOL), 1),
                Math.max(Math.min(rerankCandidateLimit, rerankPoolMax), resolvedTopK)
        );

        List<CandidateHit> rerankPool = new ArrayList<>();
        for (int i = 0; i < mergedCandidates.size() && i < rerankPoolLimit; i++) {
            rerankPool.add(mergedCandidates.get(i));
        }
        applyRerankAndBonus(rerankPool, rerankTerms, MODULE_QA.equals(resolvedModule), qaPlan);

        int resultLimit = resolvedTopK;

        List<Map<String, Object>> results = new ArrayList<>(rerankPool.stream()
                .sorted(Comparator
                        .comparingDouble(CandidateHit::finalScore).reversed()
                        .thenComparing(Comparator.comparingDouble(CandidateHit::rrfScore).reversed())
                        .thenComparingInt(CandidateHit::chapterNo)
                        .thenComparingInt(CandidateHit::chunkNo))
                .limit(resultLimit)
                .map(CandidateHit::item)
                .toList());

        if (MODULE_QA.equals(resolvedModule)) {
            return buildQaModuleResponse(
                    requestedModule,
                    bookId,
                    message,
                    resolvedTopK,
                    resolvedRrfK,
                    recallTopK,
                    rerankPool.size(),
                    queryEmbedding,
                    useRetrievalLayer,
                    verificationEnabledForRequest,
                    qaPlan,
                    results
            );
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agent", "reader-agent-v1");
        data.put("requested_module", requestedModule == null ? "" : requestedModule);
        data.put("resolved_module", MODULE_SEMANTIC);
        data.put("retrieval_mode", "hybrid_rrf_rerank");
        data.put("retrieval_layer", useRetrievalLayer ? "retrieval_subchunk" : "chunk");
        data.put("query_embedding_model", queryEmbedding.modelName());
        data.put("query_vector_dim", queryEmbedding.values().length);
        data.put("book_id", bookId);
        data.put("query", message);
        data.put("top_k", resolvedTopK);
        data.put("rrf_k", resolvedRrfK);
        data.put("recall_top_k", recallTopK);
        data.put("rerank_pool_size", rerankPool.size());
        data.put("results", results);
        data.put("message", results.isEmpty() ? "未检索到相关原文。" : "已定位相关原文片段，可点击结果跳转并高亮。");
        data.put("input_examples", semanticInputExamples());
        return data;
    }

    private Map<String, Object> buildQaModuleResponse(String requestedModule,
                                                      Long bookId,
                                                      String question,
                                                      int resolvedTopK,
                                                      int resolvedRrfK,
                                                      int recallTopK,
                                                      int rerankPoolSize,
                                                      ChunkEmbeddingService.EmbeddingVector queryEmbedding,
                                                      boolean useRetrievalLayer,
                                                      boolean verificationEnabledForRequest,
                                                      QaQueryPlan qaPlan,
                                                      List<Map<String, Object>> retrievalResults) {
        List<Map<String, Object>> qaContexts = buildQaContexts(bookId, retrievalResults, useRetrievalLayer);
        Map<String, Object> qaResult = ragQaService.answer(question, qaContexts);
        boolean success = Boolean.TRUE.equals(qaResult.get("success"));
        String answer = cleanText(toStr(qaResult, "answer"));
        String error = toStr(qaResult, "error");
        String answerType = inferAnswerType(answer);
        String questionType = inferQuestionType(question);
        if (success && !answer.isBlank() && isAnswerTypeMismatch(questionType, answerType, answer)) {
            success = false;
            error = appendError(error, "答案类型与问题类型不匹配");
            answer = "";
        }
        QaVerificationResult verification = runQaVerification(
                bookId,
                question,
                qaPlan,
                answer,
                verificationEnabledForRequest,
                useRetrievalLayer
        );
        double qaConfidence = toDouble(qaResult.get("confidence"));
        if (verification.enabled()) {
            qaConfidence = adjustConfidenceByVerification(qaConfidence, verification.score());
            if (verification.score() < qaVerificationFailThreshold) {
                success = false;
                error = appendError(error, "验证检索未通过");
                answer = "";
            }
        }
        List<Map<String, Object>> evidenceResults = buildQaEvidenceResults(qaResult, retrievalResults);
        List<Map<String, Object>> enrichedResults = attachQaEvidenceToRetrievalResults(retrievalResults, evidenceResults);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agent", "reader-agent-v1");
        data.put("requested_module", requestedModule == null ? "" : requestedModule);
        data.put("resolved_module", MODULE_QA);
        data.put("retrieval_mode", "hybrid_rrf_rerank");
        data.put("retrieval_layer", useRetrievalLayer ? "retrieval_subchunk" : "chunk");
        data.put("qa_mode", "bert_extractive_qa");
        data.put("query_embedding_model", queryEmbedding.modelName());
        data.put("query_vector_dim", queryEmbedding.values().length);
        data.put("book_id", bookId);
        data.put("query", question);
        data.put("top_k", resolvedTopK);
        data.put("rrf_k", resolvedRrfK);
        data.put("recall_top_k", recallTopK);
        data.put("rerank_pool_size", rerankPoolSize);
        data.put("answer", answer);
        data.put("qa_success", success);
        data.put("qa_confidence", qaConfidence);
        data.put("qa_model_f1", qaResult.get("model_f1"));
        data.put("qa_model_path", qaResult.get("model_path"));
        data.put("qa_error", error);
        data.put("qa_query_plan", qaPlan.toMap());
        data.put("qa_question_type", questionType);
        data.put("qa_answer_type", answerType);
        data.put("qa_verification", verification.toMap());
        data.put("qa_verification_enabled", verificationEnabledForRequest);
        data.put("qa_result", qaResult);
        data.put("qa_evidence", evidenceResults);
        data.put("results", enrichedResults);
        data.put("message", success && !answer.isBlank()
                ? answer
                : (retrievalResults.isEmpty() ? "未检索到可用于问答的相关原文。" : "已检索到相关原文，但 BERT 未能抽取出稳定答案。" + (error.isBlank() ? "" : " " + error)));
        data.put("input_examples", qaInputExamples());
        return data;
    }

    private double adjustConfidenceByVerification(double baseConfidence, double verificationScore) {
        double adjusted = baseConfidence;
        if (verificationScore >= qaVerificationPassThreshold) {
            adjusted += Math.max(qaVerificationBoost, 0.0);
        } else if (verificationScore < 0) {
            adjusted -= Math.max(qaVerificationPenalty, 0.0);
        }
        return Math.max(0.0, Math.min(1.0, adjusted));
    }

    private QaVerificationResult runQaVerification(Long bookId,
                                                   String question,
                                                   QaQueryPlan qaPlan,
                                                   String answer,
                                                   boolean verificationEnabledForRequest,
                                                   boolean useRetrievalLayer) {
        if (!verificationEnabledForRequest || answer == null || answer.isBlank()) {
            return QaVerificationResult.disabled();
        }
        List<String> queries = buildQaVerificationQueries(question, qaPlan, answer);
        if (queries.isEmpty()) {
            return QaVerificationResult.disabled();
        }

        int topK = Math.max(5, Math.min(qaVerificationTopK, MAX_RECALL_TOP_K));
        double weightedSum = 0.0;
        double weightBase = 0.0;
        int supportCount = 0;
        int conflictCount = 0;
        for (String query : queries) {
            try {
                ChunkEmbeddingService.EmbeddingVector embedding = chunkEmbeddingService.embed(query);
                String vectorLiteral = toVectorLiteral(embedding.values());
                List<Object[]> rows = useRetrievalLayer
                        ? retrievalChunkVectorRepository.semanticSearchByBookId(bookId, vectorLiteral, topK, DEFAULT_SNIPPET_LENGTH)
                        : chunkVectorRepository.semanticSearchByBookId(bookId, vectorLiteral, topK, DEFAULT_SNIPPET_LENGTH);
                int rank = 1;
                for (Object[] row : rows) {
                    String snippet = cleanText(toStr(row, useRetrievalLayer ? 9 : 7));
                    if (snippet.isBlank()) {
                        rank++;
                        continue;
                    }
                    double semantic = toDouble(row, useRetrievalLayer ? 8 : 6);
                    double cover = verificationCoverageScore(snippet, qaPlan, answer);
                    double sign = verificationSign(snippet, answer);
                    double rankWeight = 1.0 / Math.log(rank + 1.0);
                    double e = semantic * cover * sign;
                    weightedSum += rankWeight * e;
                    weightBase += rankWeight;
                    if (e > 0.25) {
                        supportCount++;
                    } else if (e < -0.20) {
                        conflictCount++;
                    }
                    rank++;
                }
            } catch (Exception ignored) {
                // verification should never break main QA flow
            }
        }
        if (weightBase <= 0) {
            return QaVerificationResult.enabled(0.0, queries, 0, 0);
        }
        double raw = weightedSum / weightBase;
        double saturation = 1.0 - Math.exp(-supportCount / 3.0);
        double score = raw * saturation;
        return QaVerificationResult.enabled(score, queries, supportCount, conflictCount);
    }

    private List<String> buildQaVerificationQueries(String question, QaQueryPlan qaPlan, String answer) {
        String subject = qaPlan.subjectTerms().isEmpty() ? "" : normalizeKeyword(qaPlan.subjectTerms().get(0));
        if (subject.isBlank() || answer.isBlank()) {
            return List.of();
        }
        Set<String> queries = new LinkedHashSet<>();
        String actionObject = buildActionObjectPhrase(question, qaPlan);
        if (!actionObject.isBlank()) {
            queries.add(subject + " " + actionObject + " " + answer);
        }
        for (String relation : qaPlan.relationTerms()) {
            String r = normalizeKeyword(relation);
            if (r.length() >= 2 && !looksLikeQuestionSentence(r)) {
                queries.add(subject + " " + r + " " + answer);
            }
        }
        queries.add(subject + " " + answer);
        queries.add(subject + " " + String.join(" ", qaPlan.queryTerms()) + " " + answer);
        return queries.stream()
                .map(this::normalizeKeyword)
                .filter(s -> s.length() >= 4)
                .limit(6)
                .toList();
    }

    private String buildActionObjectPhrase(String question, QaQueryPlan qaPlan) {
        String normalized = normalizeKeyword(question)
                .replaceAll("[？?！!。；;：:“”‘’'\"()（）\\[\\]【】《》<>]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isBlank()) {
            return "";
        }
        for (String subject : qaPlan.subjectTerms()) {
            if (!subject.isBlank()) {
                normalized = normalized.replace(subject, " ");
            }
        }
        normalized = normalized
                .replace("为什么", " ")
                .replace("为何", " ")
                .replace("原因", " ")
                .replace("谁", " ")
                .replace("是谁", " ")
                .replace("哪里", " ")
                .replace("哪儿", " ")
                .replace("何处", " ")
                .replace("什么", " ")
                .replace("怎么", " ")
                .replace("如何", " ")
                .replace("吗", " ")
                .replace("呢", " ")
                .replace("的", " ")
                .replace("是", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return normalized;
    }

    private double verificationCoverageScore(String snippet, QaQueryPlan qaPlan, String answer) {
        String subject = qaPlan.subjectTerms().isEmpty() ? "" : qaPlan.subjectTerms().get(0);
        boolean subjectHit = subject.length() >= 2 && snippet.contains(subject);
        boolean relationHit = containsAnyExact(snippet, buildQaRelationMatchTerms(qaPlan));
        boolean answerHit = answer.length() >= 1 && snippet.contains(answer);
        double score = 0.0;
        if (subjectHit) {
            score += 0.35;
        }
        if (relationHit) {
            score += 0.25;
        }
        if (answerHit) {
            score += 0.40;
        }
        return score;
    }

    private double verificationSign(String snippet, String answer) {
        if (snippet == null || snippet.isBlank() || answer == null || answer.isBlank()) {
            return 0.0;
        }
        if (!snippet.contains(answer)) {
            return 0.0;
        }
        if (snippet.contains("不是" + answer) || snippet.contains("并非" + answer) || snippet.contains("不喜欢" + answer)) {
            return -1.0;
        }
        return 1.0;
    }

    private String inferQuestionType(String question) {
        String q = normalizeKeyword(question);
        if (q.contains("谁") || q.contains("哪位") || q.contains("叫什么")) {
            return "person";
        }
        if (q.contains("哪里") || q.contains("哪儿") || q.contains("何处") || q.contains("在哪")) {
            return "location";
        }
        if (q.contains("为什么") || q.contains("为何") || q.contains("原因")) {
            return "reason";
        }
        if (q.contains("什么时候") || q.contains("何时") || q.contains("哪一年")) {
            return "time";
        }
        if (q.matches(".*(多少|几个|几次|多大|多长).*")) {
            return "number";
        }
        return "unknown";
    }

    private String inferAnswerType(String answer) {
        String a = cleanText(answer);
        if (a.isBlank()) {
            return "empty";
        }
        if (a.matches(".*(年|月|日|时|分|秒|时候|之后|之前|后来|最后).*")) {
            return "time";
        }
        if (a.matches(".*(因为|由于|为了|所以|因此|缘于|原因|以便|致使|导致|想|希望).*")) {
            return "reason";
        }
        if (a.matches(".*([0-9一二三四五六七八九十百千万两几]+).*")) {
            return "number";
        }
        if (a.matches(".*(在|于|到|位于|村|县|市|省|矿|厂|学校|医院|路|街|镇).*")) {
            return "location";
        }
        if (a.length() >= 2 && a.length() <= 8 && a.matches("^[\\p{IsHan}·]{2,8}$")) {
            return "person";
        }
        return "unknown";
    }

    private boolean isAnswerTypeMismatch(String questionType, String answerType, String answer) {
        if (answer == null || answer.isBlank()) {
            return false;
        }
        String q = questionType == null ? "unknown" : questionType;
        String a = answerType == null ? "unknown" : answerType;
        if ("unknown".equals(q)) {
            return false;
        }
        if ("person".equals(q)) {
            return !"person".equals(a);
        }
        if ("time".equals(q)) {
            return !"time".equals(a);
        }
        if ("number".equals(q)) {
            return !("number".equals(a) || looksLikeNumericPhrase(answer));
        }
        if ("location".equals(q)) {
            return "time".equals(a) || "person".equals(a);
        }
        if ("reason".equals(q)) {
            if ("person".equals(a) || "time".equals(a) || "number".equals(a)) {
                return true;
            }
            return !looksLikeReasonPhrase(answer);
        }
        return false;
    }

    private boolean looksLikeReasonPhrase(String answer) {
        String a = cleanText(answer);
        if (a.length() < 3) {
            return false;
        }
        if (a.matches(".*(因为|由于|为了|所以|因此|缘于|原因|以便|致使|导致|想|希望).*")) {
            return true;
        }
        return a.length() >= 6 && !a.matches("^[\\p{IsHan}·]{2,8}$");
    }

    private boolean looksLikeNumericPhrase(String answer) {
        String a = cleanText(answer);
        return a.matches(".*([0-9一二三四五六七八九十百千万两几]+).*");
    }

    private String appendError(String existing, String extra) {
        String base = existing == null ? "" : existing.trim();
        String added = extra == null ? "" : extra.trim();
        if (added.isBlank()) {
            return base;
        }
        if (base.isBlank()) {
            return added;
        }
        return base + "；" + added;
    }

    private boolean resolveQaVerificationEnabled(String resolvedModule, Boolean override) {
        if (!MODULE_QA.equals(resolvedModule)) {
            return false;
        }
        if (override == null) {
            return qaVerificationEnabled;
        }
        return override;
    }

    private List<Map<String, Object>> buildQaContexts(Long bookId,
                                                      List<Map<String, Object>> retrievalResults,
                                                      boolean useRetrievalLayer) {
        if (retrievalResults == null || retrievalResults.isEmpty()) {
            return List.of();
        }
        if (useRetrievalLayer) {
            return buildQaContextsFromRetrievalChunks(bookId, retrievalResults);
        }
        return buildQaContextsFromChunks(bookId, retrievalResults);
    }

    private List<Map<String, Object>> buildQaContextsFromChunks(Long bookId, List<Map<String, Object>> retrievalResults) {
        List<Long> chunkIds = retrievalResults.stream()
                .map(item -> toLong(item.get("chunk_id")))
                .filter(id -> id > 0)
                .distinct()
                .toList();
        if (chunkIds.isEmpty()) {
            return List.of();
        }

        Map<Long, Object[]> chunksById = new LinkedHashMap<>();
        for (Object[] row : chunkRepository.findQaContextRowsByBookIdAndChunkIds(bookId, chunkIds)) {
            chunksById.put(toLong(row, 0), row);
        }

        List<Map<String, Object>> contexts = new ArrayList<>();
        for (Map<String, Object> item : retrievalResults) {
            Long chunkId = toLong(item.get("chunk_id"));
            Object[] row = chunksById.get(chunkId);
            String content = cleanText(toStr(row, 5));
            if (row == null || content.isBlank()) {
                continue;
            }
            Map<String, Object> context = new LinkedHashMap<>();
            context.put("chunk_id", chunkId);
            context.put("chapter_no", toInt(row, 1));
            context.put("chunk_no", toInt(row, 2));
            context.put("char_start", toInt(row, 3));
            context.put("char_end", toInt(row, 4));
            context.put("retrieval_chunk_id", item.get("retrieval_chunk_id"));
            context.put("parent_chunk_id", item.get("parent_chunk_id"));
            context.put("semantic_score", item.get("semantic_score"));
            context.put("final_score", item.get("final_score"));
            context.put("content", content);
            contexts.add(context);
        }
        return contexts;
    }

    private List<Map<String, Object>> buildQaContextsFromRetrievalChunks(Long bookId, List<Map<String, Object>> retrievalResults) {
        List<Long> parentChunkIds = retrievalResults.stream()
                .map(item -> toLong(item.get("parent_chunk_id")))
                .filter(id -> id > 0)
                .distinct()
                .toList();
        if (parentChunkIds.isEmpty()) {
            return List.of();
        }

        Map<Long, List<Object[]>> byParent = new LinkedHashMap<>();
        Map<Long, Object[]> byRetrievalChunkId = new LinkedHashMap<>();
        for (Object[] row : retrievalChunkRepository.findQaRowsByBookIdAndParentChunkIds(bookId, parentChunkIds)) {
            Long retrievalChunkId = toLong(row, 0);
            Long parentChunkId = toLong(row, 1);
            byRetrievalChunkId.put(retrievalChunkId, row);
            byParent.computeIfAbsent(parentChunkId, ignored -> new ArrayList<>()).add(row);
        }
        if (byRetrievalChunkId.isEmpty()) {
            return List.of();
        }

        List<Map<String, Object>> contexts = new ArrayList<>();
        Set<Long> seenContextIds = new LinkedHashSet<>();
        for (Map<String, Object> item : retrievalResults) {
            Long retrievalChunkId = toLong(item.get("retrieval_chunk_id"));
            Object[] hitRow = byRetrievalChunkId.get(retrievalChunkId);
            if (hitRow == null) {
                continue;
            }
            Long parentChunkId = toLong(hitRow, 1);
            Integer hitSubchunkNo = toInt(hitRow, 4);
            List<Object[]> siblings = byParent.getOrDefault(parentChunkId, List.of());
            if (siblings.isEmpty()) {
                continue;
            }

            List<Object[]> selected = new ArrayList<>();
            for (Object[] row : siblings) {
                Integer subchunkNo = toInt(row, 4);
                if (Math.abs(subchunkNo - hitSubchunkNo) <= 1) {
                    selected.add(row);
                }
            }
            if (selected.isEmpty()) {
                selected.add(hitRow);
            }
            selected.sort(Comparator.comparingInt(row -> toInt(row, 4)));

            for (Object[] row : selected) {
                Long contextRetrievalChunkId = toLong(row, 0);
                if (contextRetrievalChunkId <= 0 || !seenContextIds.add(contextRetrievalChunkId)) {
                    continue;
                }
                String content = cleanText(toStr(row, 7));
                if (content.isBlank()) {
                    continue;
                }
                Map<String, Object> context = new LinkedHashMap<>();
                context.put("context_id", "retrieval-" + contextRetrievalChunkId);
                context.put("retrieval_chunk_id", contextRetrievalChunkId);
                context.put("parent_chunk_id", parentChunkId);
                context.put("chunk_id", parentChunkId);
                context.put("chapter_no", toInt(row, 2));
                context.put("chunk_no", toInt(row, 3));
                context.put("subchunk_no", toInt(row, 4));
                context.put("char_start", toInt(row, 5));
                context.put("char_end", toInt(row, 6));
                context.put("source_chunk_ids", List.of(contextRetrievalChunkId));
                context.put("semantic_score", item.get("semantic_score"));
                context.put("final_score", item.get("final_score"));
                context.put("content", content);
                contexts.add(context);
            }
        }
        return contexts;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> buildQaEvidenceResults(Map<String, Object> qaResult, List<Map<String, Object>> retrievalResults) {
        Object rawEvidence = qaResult.get("evidence");
        if (!(rawEvidence instanceof List<?> evidenceList) || evidenceList.isEmpty()) {
            return List.of();
        }

        Map<Long, Map<String, Object>> retrievalByRetrievalChunk = new LinkedHashMap<>();
        Map<Long, Map<String, Object>> retrievalByParentChunk = new LinkedHashMap<>();
        for (Map<String, Object> item : retrievalResults) {
            retrievalByRetrievalChunk.put(toLong(item.get("retrieval_chunk_id")), item);
            retrievalByParentChunk.put(toLong(item.get("chunk_id")), item);
        }

        List<Map<String, Object>> results = new ArrayList<>();
        for (Object rawItem : evidenceList) {
            if (!(rawItem instanceof Map<?, ?> rawMap)) {
                continue;
            }
            Map<String, Object> evidence = (Map<String, Object>) rawMap;
            Long retrievalChunkId = toLong(evidence.get("retrieval_chunk_id"));
            Long chunkId = toLong(evidence.get("chunk_id"));
            Map<String, Object> base = retrievalByRetrievalChunk.get(retrievalChunkId);
            if (base == null) {
                base = retrievalByParentChunk.get(chunkId);
            }
            if (base == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>(base);
            item.put("match_type", "qa_evidence");
            item.put("answer", cleanText(String.valueOf(evidence.getOrDefault("answer", ""))));
            item.put("qa_score", evidence.get("score"));
            item.put("qa_confidence", evidence.get("confidence"));
            item.put("retrieval_chunk_id", evidence.get("retrieval_chunk_id"));
            item.put("answer_char_start", evidence.get("char_start"));
            item.put("answer_char_end", evidence.get("char_end"));
            item.put("snippet", cleanText(String.valueOf(evidence.getOrDefault("snippet", ""))));
            results.add(item);
        }
        return results;
    }

    private List<Map<String, Object>> attachQaEvidenceToRetrievalResults(List<Map<String, Object>> retrievalResults,
                                                                          List<Map<String, Object>> evidenceResults) {
        if (retrievalResults == null || retrievalResults.isEmpty()) {
            return List.of();
        }
        if (evidenceResults == null || evidenceResults.isEmpty()) {
            return retrievalResults;
        }

        Map<Long, Map<String, Object>> evidenceByRetrievalChunkId = new LinkedHashMap<>();
        for (Map<String, Object> evidence : evidenceResults) {
            Long retrievalChunkId = toLong(evidence.get("retrieval_chunk_id"));
            if (retrievalChunkId > 0 && !evidenceByRetrievalChunkId.containsKey(retrievalChunkId)) {
                evidenceByRetrievalChunkId.put(retrievalChunkId, evidence);
            }
        }

        List<Map<String, Object>> merged = new ArrayList<>(retrievalResults.size());
        for (Map<String, Object> base : retrievalResults) {
            Map<String, Object> item = new LinkedHashMap<>(base);
            Map<String, Object> evidence = evidenceByRetrievalChunkId.get(toLong(base.get("retrieval_chunk_id")));
            if (evidence != null) {
                item.put("qa_evidence_hit", 1);
                item.put("answer", cleanText(String.valueOf(evidence.getOrDefault("answer", ""))));
                item.put("qa_score", evidence.get("qa_score"));
                item.put("qa_confidence", evidence.get("qa_confidence"));
                item.put("answer_char_start", evidence.get("answer_char_start"));
                item.put("answer_char_end", evidence.get("answer_char_end"));
            } else {
                item.put("qa_evidence_hit", 0);
            }
            merged.add(item);
        }
        return merged;
    }

    private void mergeQaSemanticExpansionRows(Map<Long, CandidateHit> hits,
                                              Long bookId,
                                              QaQueryPlan qaPlan,
                                              int candidateLimit,
                                              boolean useRetrievalLayer) {
        for (String query : buildQaSemanticExpansionQueries(qaPlan)) {
            try {
                ChunkEmbeddingService.EmbeddingVector embedding = chunkEmbeddingService.embed(query);
                String vectorLiteral = toVectorLiteral(embedding.values());
                int perQueryLimit = Math.max(10, Math.min(candidateLimit / 2, 40));
                List<Object[]> rows = useRetrievalLayer
                        ? retrievalChunkVectorRepository.semanticSearchByBookId(bookId, vectorLiteral, perQueryLimit, DEFAULT_SNIPPET_LENGTH)
                        : chunkVectorRepository.semanticSearchByBookId(bookId, vectorLiteral, perQueryLimit, DEFAULT_SNIPPET_LENGTH);
                mergeSemanticRows(hits, rows, useRetrievalLayer);
            } catch (Exception ignored) {
                // best-effort enhancement for QA only; keep main query path stable.
            }
        }
    }

    private List<String> buildQaSemanticExpansionQueries(QaQueryPlan qaPlan) {
        if (qaPlan == null) {
            return List.of();
        }
        Set<String> queries = new LinkedHashSet<>();
        for (String subject : qaPlan.subjectTerms()) {
            String s = normalizeKeyword(subject);
            if (s.length() >= 2) {
                queries.add(s);
            }
        }
        String primarySubject = qaPlan.subjectTerms().isEmpty() ? "" : normalizeKeyword(qaPlan.subjectTerms().get(0));
        int relationLimit = 0;
        for (String relation : qaPlan.relationTerms()) {
            String r = normalizeKeyword(relation);
            if (r.length() < 2) {
                continue;
            }
            if (!primarySubject.isBlank()) {
                queries.add(primarySubject + " " + r);
            }
            if (++relationLimit >= 2) {
                break;
            }
        }
        for (String term : qaPlan.queryTerms()) {
            String t = normalizeKeyword(term);
            if (t.length() >= 2) {
                queries.add(t);
            }
            if (queries.size() >= 6) {
                break;
            }
        }
        return new ArrayList<>(queries);
    }

    private void mergeKeywordRows(Map<Long, CandidateHit> hits,
                                  Long bookId,
                                  String message,
                                  List<String> terms,
                                  int candidateLimit,
                                  boolean useRetrievalLayer,
                                  boolean includeExactQuery) {
        String exact = normalizeKeyword(message);
        Set<String> seenKeyword = new LinkedHashSet<>();

        if (includeExactQuery && exact.length() >= 2) {
            seenKeyword.add(exact);
            mergeKeywordRows(
                    hits,
                    useRetrievalLayer
                            ? retrievalChunkVectorRepository.keywordSearchByBookId(bookId, exact, candidateLimit, DEFAULT_SNIPPET_LENGTH)
                            : chunkVectorRepository.keywordSearchByBookId(bookId, exact, candidateLimit, DEFAULT_SNIPPET_LENGTH),
                    useRetrievalLayer,
                    true
            );
        }

        for (String term : terms) {
            if (term.length() < 2 || !seenKeyword.add(term)) {
                continue;
            }
            mergeKeywordRows(
                    hits,
                    useRetrievalLayer
                            ? retrievalChunkVectorRepository.keywordSearchByBookId(bookId, term, candidateLimit, DEFAULT_SNIPPET_LENGTH)
                            : chunkVectorRepository.keywordSearchByBookId(bookId, term, candidateLimit, DEFAULT_SNIPPET_LENGTH),
                    useRetrievalLayer,
                    false
            );
        }
    }

    private void mergeQaCoOccurrenceRows(Map<Long, CandidateHit> hits,
                                         Long bookId,
                                         QaQueryPlan qaPlan,
                                         int candidateLimit,
                                         boolean useRetrievalLayer) {
        List<String> usefulTerms = new ArrayList<>();
        if (!qaPlan.subjectTerms().isEmpty()) {
            usefulTerms.add(qaPlan.subjectTerms().get(0));
        }
        for (String term : qaPlan.relationTerms()) {
            String t = normalizeKeyword(term);
            if (t.length() >= 2 && !usefulTerms.contains(t)) {
                usefulTerms.add(t);
            }
        }
        if (usefulTerms.size() < 2) {
            usefulTerms = qaPlan.queryTerms().stream()
                    .map(this::normalizeKeyword)
                    .filter(term -> term.length() >= 2)
                    .filter(term -> !looksLikeQuestionSentence(term))
                    .distinct()
                    .toList();
        }
        if (usefulTerms.size() < 2) {
            return;
        }

        String primary = qaPlan.subjectTerms().isEmpty() ? usefulTerms.get(0) : qaPlan.subjectTerms().get(0);
        int limit = Math.max(candidateLimit, MIN_QA_RECALL_TOP_K);
        for (int i = 1; i < usefulTerms.size() && i <= 4; i++) {
            mergeKeywordRows(
                    hits,
                    useRetrievalLayer
                            ? retrievalChunkVectorRepository.keywordCoOccurrenceSearchByBookId(
                            bookId,
                            primary,
                            usefulTerms.get(i),
                            limit,
                            DEFAULT_SNIPPET_LENGTH
                    )
                            : chunkVectorRepository.keywordCoOccurrenceSearchByBookId(
                            bookId,
                            primary,
                            usefulTerms.get(i),
                            limit,
                            DEFAULT_SNIPPET_LENGTH
                    ),
                    useRetrievalLayer,
                    true
            );
        }
    }

    private void mergeKeywordRows(Map<Long, CandidateHit> hits, List<Object[]> rows, boolean useRetrievalLayer, boolean exactQuery) {
        int rank = 1;
        for (Object[] row : rows) {
            Long chunkId = toLong(row, 0);
            if (chunkId <= 0) {
                rank++;
                continue;
            }
            CandidateHit hit = hits.computeIfAbsent(chunkId, ignored -> new CandidateHit(rowToResult(row, useRetrievalLayer)));
            hit.applyKeywordRank(rank, exactQuery);
            rank++;
        }
    }

    private void mergeSemanticRows(Map<Long, CandidateHit> hits, List<Object[]> rows, boolean useRetrievalLayer) {
        int rank = 1;
        for (Object[] row : rows) {
            Long chunkId = toLong(row, 0);
            double semanticScore = useRetrievalLayer ? toDouble(row, 8) : toDouble(row, 6);
            if (chunkId <= 0 || semanticScore < MIN_SEMANTIC_SCORE) {
                rank++;
                continue;
            }
            CandidateHit hit = hits.computeIfAbsent(chunkId, ignored -> new CandidateHit(rowToResult(row, useRetrievalLayer)));
            hit.applySemanticRank(rank, semanticScore);
            rank++;
        }
    }

    private double reciprocalRankScore(int rank, int k) {
        if (rank <= 0) {
            return 0.0;
        }
        return 1.0 / (k + rank);
    }

    private void applyRerankAndBonus(List<CandidateHit> pool,
                                     List<String> terms,
                                     boolean qaMode,
                                     QaQueryPlan qaPlan) {
        double semanticMin = Double.POSITIVE_INFINITY;
        double semanticMax = Double.NEGATIVE_INFINITY;
        double lexicalMin = Double.POSITIVE_INFINITY;
        double lexicalMax = Double.NEGATIVE_INFINITY;
        double resolvedExactBonus = Math.max(exactHitBonus, 0.0);
        List<String> relationMatchTerms = qaMode ? buildQaRelationMatchTerms(qaPlan) : List.of();

        for (CandidateHit hit : pool) {
            semanticMin = Math.min(semanticMin, hit.semanticScore());
            semanticMax = Math.max(semanticMax, hit.semanticScore());
            lexicalMin = Math.min(lexicalMin, hit.lexicalScore());
            lexicalMax = Math.max(lexicalMax, hit.lexicalScore());
        }

        for (CandidateHit hit : pool) {
            String snippet = toStr(hit.item(), "snippet");
            double termCoverage = termCoverage(snippet, terms);
            double semanticNorm = minMaxNormalize(hit.semanticScore(), semanticMin, semanticMax);
            double lexicalNorm = minMaxNormalize(hit.lexicalScore(), lexicalMin, lexicalMax);
            double rerankerScore = qaMode
                    ? (0.80 * semanticNorm + 0.12 * lexicalNorm + 0.08 * termCoverage)
                    : (0.65 * semanticNorm + 0.25 * lexicalNorm + 0.10 * termCoverage);
            boolean exactHit = hit.exactHit() || containsAnyExact(snippet, terms);
            double qaHintScore = qaMode ? qaHintScore(snippet, qaPlan) : 0.0;
            boolean subjectHit = qaMode && containsAnyExact(snippet, qaPlan == null ? List.of() : qaPlan.subjectTerms());
            boolean relationHit = qaMode && containsAnyExact(snippet, relationMatchTerms);
            double subjectPenalty = (qaMode && !subjectHit) ? -0.18 : 0.0;
            double relationPenalty = (qaMode
                    && qaPlan != null
                    && !qaPlan.relationTerms().isEmpty()
                    && !relationHit) ? -0.08 : 0.0;
            double finalScore = rerankerScore
                    + (exactHit ? resolvedExactBonus : 0.0)
                    + (qaMode ? 0.06 * qaHintScore : 0.0)
                    + subjectPenalty
                    + relationPenalty;

            hit.setRerankerScore(rerankerScore);
            hit.setExactHit(exactHit);
            hit.setQaHintScore(qaHintScore);
            hit.setFinalScore(finalScore);
            hit.markAsHybridResult();
        }
    }

    private double qaHintScore(String text, QaQueryPlan plan) {
        if (plan == null) {
            return 0.0;
        }
        double subjectHit = containsAnyExact(text, plan.subjectTerms()) ? 1.0 : 0.0;
        double relationHit = containsAnyExact(text, plan.relationTerms()) ? 1.0 : 0.0;
        double answerTypeHit = containsAnyExact(text, plan.answerHints()) ? 1.0 : 0.0;
        return 0.45 * subjectHit + 0.35 * relationHit + 0.20 * answerTypeHit;
    }

    private double termCoverage(String text, List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return 0.0;
        }
        String normalized = (text == null ? "" : text).toLowerCase(Locale.ROOT);
        if (normalized.isBlank()) {
            return 0.0;
        }
        int hitCount = 0;
        for (String term : terms) {
            String t = term == null ? "" : term.trim().toLowerCase(Locale.ROOT);
            if (t.length() < 2) {
                continue;
            }
            if (normalized.contains(t)) {
                hitCount++;
            }
        }
        if (hitCount <= 0) {
            return 0.0;
        }
        return hitCount / (double) Math.max(terms.size(), 1);
    }

    private boolean containsAnyExact(String text, List<String> terms) {
        if (terms == null || terms.isEmpty()) {
            return false;
        }
        String normalized = (text == null ? "" : text).toLowerCase(Locale.ROOT);
        for (String term : terms) {
            String t = term == null ? "" : term.trim().toLowerCase(Locale.ROOT);
            if (t.length() < 2) {
                continue;
            }
            if (normalized.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private double minMaxNormalize(double value, double min, double max) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        if (!Double.isFinite(min) || !Double.isFinite(max) || max - min < 1e-9) {
            return value > 0 ? 1.0 : 0.0;
        }
        return (value - min) / (max - min);
    }

    private Map<String, Object> rowToResult(Object[] row, boolean useRetrievalLayer) {
        Map<String, Object> item = new LinkedHashMap<>();
        if (useRetrievalLayer) {
            item.put("retrieval_chunk_id", toLong(row, 0));
            item.put("parent_chunk_id", toLong(row, 1));
            item.put("chunk_id", toLong(row, 1));
            item.put("chapter_no", toInt(row, 2));
            item.put("chunk_no", toInt(row, 3));
            item.put("subchunk_no", toInt(row, 4));
            item.put("char_start", toInt(row, 5));
            item.put("char_end", toInt(row, 6));
            item.put("token_count", toInt(row, 7));
            item.put("semantic_score", toDouble(row, 8));
            item.put("snippet", cleanText(toStr(row, 9)));
        } else {
            item.put("retrieval_chunk_id", toLong(row, 0));
            item.put("parent_chunk_id", toLong(row, 0));
            item.put("chunk_id", toLong(row, 0));
            item.put("chapter_no", toInt(row, 1));
            item.put("chunk_no", toInt(row, 2));
            item.put("subchunk_no", 1);
            item.put("char_start", toInt(row, 3));
            item.put("char_end", toInt(row, 4));
            item.put("token_count", toInt(row, 5));
            item.put("semantic_score", toDouble(row, 6));
            item.put("snippet", cleanText(toStr(row, 7)));
        }
        item.put("match_type", "semantic");
        item.put("bm25_rank", 0);
        item.put("vector_rank", 0);
        item.put("bm25_score", 0.0);
        item.put("rrf_score", 0.0);
        item.put("reranker_score", 0.0);
        item.put("qa_hint_score", 0.0);
        item.put("exact_hit", 0);
        item.put("final_score", 0.0);
        item.put("keyword_hit", 0);
        return item;
    }

    private List<String> extractSearchTerms(String message) {
        String normalized = normalizeKeyword(message);
        if (normalized.isBlank()) {
            return List.of();
        }

        Set<String> terms = new LinkedHashSet<>();
        for (String part : normalized.split("[\\s,，。！？；：、“”‘’（）()\\[\\]【】《》<>]+")) {
            String term = part.trim();
            if (term.length() >= 2) {
                terms.add(term);
            }
            addChineseQuestionTerms(terms, term);
        }
        if (terms.isEmpty() && normalized.length() >= 2) {
            terms.add(normalized);
        }
        return new ArrayList<>(terms);
    }

    private void addChineseQuestionTerms(Set<String> terms, String rawTerm) {
        if (rawTerm == null || rawTerm.isBlank()) {
            return;
        }

        String text = rawTerm
                .replaceAll("[^\\p{IsHan}A-Za-z0-9]", "")
                .replace("在哪里", "|")
                .replace("在哪儿", "|")
                .replace("在何处", "|")
                .replace("哪里", "|")
                .replace("哪儿", "|")
                .replace("何处", "|")
                .replace("为什么", "|")
                .replace("怎么样", "|")
                .replace("怎么", "|")
                .replace("如何", "|")
                .replace("什么", "|")
                .replace("是谁", "|")
                .replace("谁", "|")
                .replace("是否", "|")
                .replace("是不是", "|")
                .replace("多少", "|")
                .replace("几个", "|");

        for (String part : text.split("\\|+")) {
            String cleaned = part
                    .replaceAll("^[的是在有和与及了着过吗呢啊呀吧]+", "")
                    .replaceAll("[的是在有和与及了着过吗呢啊呀吧]+$", "");
            if (cleaned.length() >= 2) {
                terms.add(cleaned);
            }
        }
    }

    private List<String> buildQaKeywordTerms(QaQueryPlan plan) {
        if (plan == null) {
            return List.of();
        }
        Set<String> terms = new LinkedHashSet<>();
        for (String subject : plan.subjectTerms()) {
            String s = normalizeKeyword(subject);
            if (s.length() >= 2) {
                terms.add(s);
            }
        }
        if (!plan.subjectTerms().isEmpty()) {
            String subject = normalizeKeyword(plan.subjectTerms().get(0));
            for (String relation : plan.relationTerms()) {
                String r = normalizeKeyword(relation);
                if (r.length() >= 2) {
                    terms.add(subject + r);
                    for (String variant : relationVariants(r)) {
                        terms.add(subject + variant);
                    }
                }
            }
        }
        if (terms.isEmpty()) {
            for (String t : plan.queryTerms()) {
                String normalized = normalizeKeyword(t);
                if (normalized.length() >= 2) {
                    terms.add(normalized);
                }
                if (terms.size() >= 3) {
                    break;
                }
            }
        }
        return new ArrayList<>(terms);
    }

    private List<String> buildQaRerankTerms(QaQueryPlan plan) {
        if (plan == null) {
            return List.of();
        }
        Set<String> terms = new LinkedHashSet<>();
        for (String subject : plan.subjectTerms()) {
            String s = normalizeKeyword(subject);
            if (s.length() >= 2) {
                terms.add(s);
            }
        }
        for (String relation : plan.relationTerms()) {
            String r = normalizeKeyword(relation);
            if (r.length() >= 2) {
                terms.add(r);
                terms.addAll(relationVariants(r));
            }
        }
        if (terms.isEmpty()) {
            return plan.queryTerms();
        }
        return new ArrayList<>(terms);
    }

    private List<String> buildQaRelationMatchTerms(QaQueryPlan plan) {
        if (plan == null) {
            return List.of();
        }
        Set<String> terms = new LinkedHashSet<>();
        for (String relation : plan.relationTerms()) {
            String r = normalizeKeyword(relation);
            if (r.length() >= 2) {
                terms.add(r);
                terms.addAll(relationVariants(r));
            }
        }
        return new ArrayList<>(terms);
    }

    private List<String> relationVariants(String relation) {
        if (relation == null || relation.isBlank()) {
            return List.of();
        }
        return switch (relation) {
            case "喜欢" -> List.of("爱", "爱着", "爱上", "钟情");
            case "哥哥" -> List.of("哥", "兄长", "大哥");
            case "弟弟" -> List.of("弟", "兄弟");
            case "妻子" -> List.of("媳妇", "老婆", "爱人");
            case "丈夫" -> List.of("男人", "老公", "爱人");
            default -> List.of();
        };
    }

    private QaQueryPlan planQaQuery(String message) {
        String normalized = normalizeKeyword(message)
                .replaceAll("[？?！!。；;：:“”‘’'\"()（）\\[\\]【】《》<>]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (normalized.isBlank()) {
            return QaQueryPlan.empty(message);
        }

        Set<String> subjects = new LinkedHashSet<>();
        Set<String> relations = new LinkedHashSet<>();
        Set<String> expanded = new LinkedHashSet<>();
        Set<String> hints = new LinkedHashSet<>();

        for (String part : extractSearchTerms(normalized)) {
            if (part.length() >= 2) {
                expanded.add(part);
            }
        }

        addRelationHints(normalized, relations, hints);

        String[] parts = normalized.split("\\s+");
        for (String part : parts) {
            if (part.length() >= 2 && !looksLikeQuestionSentence(part)) {
                subjects.add(part);
                break;
            }
        }
        if (subjects.isEmpty()) {
            for (String part : extractSearchTerms(normalized)) {
                if (part.length() >= 2 && !looksLikeQuestionSentence(part)) {
                    subjects.add(part);
                    break;
                }
            }
        }

        Set<String> queryTerms = new LinkedHashSet<>(subjects);
        queryTerms.addAll(relations);
        queryTerms.addAll(expanded);
        if (queryTerms.isEmpty() && normalized.length() >= 2) {
            queryTerms.add(normalized);
        }
        return new QaQueryPlan(
                message == null ? "" : message.trim(),
                normalized,
                new ArrayList<>(subjects),
                new ArrayList<>(relations),
                new ArrayList<>(expanded),
                new ArrayList<>(hints),
                new ArrayList<>(queryTerms)
        );
    }

    private void addRelationHints(String normalized, Set<String> relations, Set<String> hints) {
        if (normalized.contains("哥哥") || normalized.contains("弟弟") || normalized.contains("父亲")
                || normalized.contains("母亲") || normalized.contains("喜欢") || normalized.contains("妻子")
                || normalized.contains("丈夫") || normalized.contains("朋友")) {
            relations.addAll(List.of("哥哥", "弟弟", "父亲", "母亲", "喜欢", "妻子", "丈夫", "朋友"));
            relations.removeIf(r -> !normalized.contains(r));
            hints.addAll(List.of("他", "她", "其", "兄", "姐", "弟", "妹"));
        }
        if (normalized.contains("哪里") || normalized.contains("哪儿") || normalized.contains("何处")
                || normalized.contains("在哪里") || normalized.contains("在哪儿")
                || normalized.contains("打工") || normalized.contains("上班")
                || normalized.contains("居住")) {
            relations.addAll(List.of("哪里", "打工", "上班", "居住"));
            hints.addAll(List.of("在", "到", "去", "位于", "地点", "地方"));
        }
        if (normalized.contains("为什么") || normalized.contains("原因") || normalized.contains("为何")) {
            relations.addAll(List.of("为什么", "原因", "为何"));
            hints.addAll(List.of("因为", "由于", "所以", "导致"));
        }
        if (normalized.contains("什么时候") || normalized.contains("哪一年") || normalized.contains("何时")) {
            relations.addAll(List.of("什么时候", "哪一年", "何时"));
            hints.addAll(List.of("年", "月", "日", "当时", "后来"));
        }
    }

    private String normalizeKeyword(String message) {
        return message == null ? "" : message.trim().replaceAll("\\s+", " ");
    }

    private boolean looksLikeQuestionSentence(String text) {
        if (text == null) {
            return false;
        }
        return text.contains("谁")
                || text.contains("哪里")
                || text.contains("哪儿")
                || text.contains("何处")
                || text.contains("什么")
                || text.contains("为什么")
                || text.contains("怎么")
                || text.contains("如何")
                || text.contains("是否");
    }

    private String cleanText(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        return text
                .replace("\uFFFD", "")
                .replaceAll("[\\p{Cntrl}&&[^\r\n\t]]", "")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private Map<String, Object> buildUnsupportedModuleResponse(String requestedModule, String resolvedModule) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("agent", "reader-agent-v1");
        data.put("requested_module", requestedModule == null ? "" : requestedModule);
        data.put("resolved_module", resolvedModule);
        data.put("message", "当前 Agent 已接入智能检索和智能问答，请切换到对应模块后再发送。");
        data.put("results", List.of());
        data.put("input_examples", semanticInputExamples());
        return data;
    }

    private List<String> semanticInputExamples() {
        return List.of(
                "孙少平",
                "孙少平 黄原 揽工",
                "孙少平 煤矿 下井",
                "双水村 孙少平 打工"
        );
    }

    private List<String> qaInputExamples() {
        return List.of(
                "孙少平在哪里打工？",
                "孙少平为什么离开双水村？",
                "田润叶喜欢谁？",
                "少安办砖厂遇到了什么困难？"
        );
    }

    private int normalizeTopK(Integer topK) {
        if (topK == null) {
            return DEFAULT_TOP_K;
        }
        if (topK < 1) {
            return 1;
        }
        return Math.min(topK, MAX_TOP_K);
    }

    private String normalizeModule(String requestedModule) {
        String raw = requestedModule == null ? "" : requestedModule.trim().toLowerCase(Locale.ROOT);
        if (raw.isBlank()) {
            return MODULE_SEMANTIC;
        }
        if (raw.contains("semantic") || raw.contains("search") || raw.contains("检索")) {
            return MODULE_SEMANTIC;
        }
        if (raw.contains("summary") || raw.contains("摘要")) {
            return MODULE_SUMMARY;
        }
        if (raw.contains("qa") || raw.contains("问答")) {
            return MODULE_QA;
        }
        if (raw.contains("auto") || raw.contains("agent")) {
            return MODULE_SEMANTIC;
        }
        return MODULE_UNKNOWN;
    }

    private String toVectorLiteral(double[] values) {
        if (values == null || values.length == 0) {
            return "[0]";
        }
        StringBuilder sb = new StringBuilder(values.length * 10 + 2);
        sb.append("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) {
                sb.append(",");
            }
            sb.append(values[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    private String toStr(Object[] row, int idx) {
        if (row == null || idx < 0 || idx >= row.length || row[idx] == null) {
            return "";
        }
        return String.valueOf(row[idx]);
    }

    private String toStr(Map<String, Object> item, String key) {
        if (item == null || key == null || key.isBlank()) {
            return "";
        }
        Object value = item.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private Long toLong(Object[] row, int idx) {
        if (row == null || idx < 0 || idx >= row.length || row[idx] == null) {
            return 0L;
        }
        Object v = row[idx];
        return toLong(v);
    }

    private Long toLong(Object value) {
        if (value == null) {
            return 0L;
        }
        Object v = value;
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(v));
        } catch (Exception ex) {
            return 0L;
        }
    }

    private Integer toInt(Object[] row, int idx) {
        if (row == null || idx < 0 || idx >= row.length || row[idx] == null) {
            return 0;
        }
        Object v = row[idx];
        if (v instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v));
        } catch (Exception ex) {
            return 0;
        }
    }

    private Double toDouble(Object[] row, int idx) {
        if (row == null || idx < 0 || idx >= row.length || row[idx] == null) {
            return 0.0;
        }
        Object v = row[idx];
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(v));
        } catch (Exception ex) {
            return 0.0;
        }
    }

    private Double toDouble(Object value) {
        if (value == null) {
            return 0.0;
        }
        if (value instanceof Number n) {
            return n.doubleValue();
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (Exception ex) {
            return 0.0;
        }
    }

    private static final class QaQueryPlan {
        private final String rawQuestion;
        private final String normalizedQuestion;
        private final List<String> subjectTerms;
        private final List<String> relationTerms;
        private final List<String> expandedTerms;
        private final List<String> answerHints;
        private final List<String> queryTerms;

        private QaQueryPlan(String rawQuestion,
                            String normalizedQuestion,
                            List<String> subjectTerms,
                            List<String> relationTerms,
                            List<String> expandedTerms,
                            List<String> answerHints,
                            List<String> queryTerms) {
            this.rawQuestion = rawQuestion == null ? "" : rawQuestion;
            this.normalizedQuestion = normalizedQuestion == null ? "" : normalizedQuestion;
            this.subjectTerms = subjectTerms == null ? List.of() : subjectTerms;
            this.relationTerms = relationTerms == null ? List.of() : relationTerms;
            this.expandedTerms = expandedTerms == null ? List.of() : expandedTerms;
            this.answerHints = answerHints == null ? List.of() : answerHints;
            this.queryTerms = queryTerms == null ? List.of() : queryTerms;
        }

        private static QaQueryPlan empty(String message) {
            return new QaQueryPlan(
                    message == null ? "" : message.trim(),
                    "",
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()
            );
        }

        private List<String> subjectTerms() {
            return subjectTerms;
        }

        private List<String> relationTerms() {
            return relationTerms;
        }

        private List<String> answerHints() {
            return answerHints;
        }

        private List<String> queryTerms() {
            return queryTerms;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("raw_question", rawQuestion);
            data.put("normalized_question", normalizedQuestion);
            data.put("subject_terms", subjectTerms);
            data.put("relation_terms", relationTerms);
            data.put("expanded_terms", expandedTerms);
            data.put("answer_hints", answerHints);
            data.put("query_terms", queryTerms);
            return data;
        }
    }

    private static final class QaVerificationResult {
        private final boolean enabled;
        private final double score;
        private final List<String> queries;
        private final int supportCount;
        private final int conflictCount;

        private QaVerificationResult(boolean enabled,
                                     double score,
                                     List<String> queries,
                                     int supportCount,
                                     int conflictCount) {
            this.enabled = enabled;
            this.score = score;
            this.queries = queries == null ? List.of() : queries;
            this.supportCount = supportCount;
            this.conflictCount = conflictCount;
        }

        private static QaVerificationResult disabled() {
            return new QaVerificationResult(false, 0.0, List.of(), 0, 0);
        }

        private static QaVerificationResult enabled(double score, List<String> queries, int supportCount, int conflictCount) {
            return new QaVerificationResult(true, score, queries, supportCount, conflictCount);
        }

        private boolean enabled() {
            return enabled;
        }

        private double score() {
            return score;
        }

        private Map<String, Object> toMap() {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("enabled", enabled);
            data.put("score", score);
            data.put("queries", queries);
            data.put("support_count", supportCount);
            data.put("conflict_count", conflictCount);
            return data;
        }
    }

    private static final class CandidateHit {
        private final Map<String, Object> item;
        private int semanticRank;
        private int bm25Rank;
        private double semanticScore;
        private double lexicalScore;
        private double rrfScore;
        private double rerankerScore;
        private double finalScore;
        private boolean exactHit;

        private CandidateHit(Map<String, Object> item) {
            this.item = item;
        }

        private Map<String, Object> item() {
            return item;
        }

        private void applySemanticRank(int rank, double score) {
            if (semanticRank == 0 || rank < semanticRank) {
                semanticRank = rank;
            }
            semanticScore = Math.max(semanticScore, score);
            item.put("semantic_score", semanticScore);
            item.put("vector_rank", semanticRank);
        }

        private void applyKeywordRank(int rank, boolean exactQuery) {
            if (bm25Rank == 0 || rank < bm25Rank) {
                bm25Rank = rank;
            }
            double rankSignal = 1.0 / (1.0 + rank);
            lexicalScore += exactQuery ? rankSignal * 1.2 : rankSignal;
            if (exactQuery) {
                exactHit = true;
            }
            item.put("bm25_rank", bm25Rank);
            item.put("bm25_score", lexicalScore);
            item.put("keyword_hit", 1);
            item.put("match_type", "keyword");
        }

        private int chapterNo() {
            Object v = item.get("chapter_no");
            return v instanceof Number n ? n.intValue() : 0;
        }

        private int chunkNo() {
            Object v = item.get("chunk_no");
            return v instanceof Number n ? n.intValue() : 0;
        }

        private int semanticRank() {
            return semanticRank;
        }

        private int bm25Rank() {
            return bm25Rank;
        }

        private double semanticScore() {
            return semanticScore;
        }

        private double lexicalScore() {
            return lexicalScore;
        }

        private double rrfScore() {
            return rrfScore;
        }

        private void setRrfScore(double rrfScore) {
            this.rrfScore = rrfScore;
            item.put("rrf_score", rrfScore);
        }

        private void setRerankerScore(double rerankerScore) {
            this.rerankerScore = rerankerScore;
            item.put("reranker_score", rerankerScore);
        }

        private void setQaHintScore(double qaHintScore) {
            item.put("qa_hint_score", qaHintScore);
        }

        private void setFinalScore(double finalScore) {
            this.finalScore = finalScore;
            item.put("final_score", finalScore);
        }

        private void setExactHit(boolean exactHit) {
            this.exactHit = exactHit;
            item.put("exact_hit", exactHit ? 1 : 0);
        }

        private boolean exactHit() {
            return exactHit;
        }

        private double finalScore() {
            return finalScore;
        }

        private void markAsHybridResult() {
            item.put("match_type", "hybrid");
        }
    }
}




