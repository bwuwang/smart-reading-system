package com.smartreading.bookpipeline.service;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class ChunkEmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(ChunkEmbeddingService.class);

    private final LocalHashEmbeddingService localHashEmbeddingService;
    private final RestTemplate restTemplate = new RestTemplate();

    @Value("${embedding.service.enabled:true}")
    private boolean remoteEnabled;

    @Value("${embedding.service.url:http://127.0.0.1:8002/api/embed}")
    private String remoteUrl;

    @Value("${embedding.service.batch-url:http://127.0.0.1:8002/api/embed/batch}")
    private String remoteBatchUrl;

    @Value("${embedding.service.model:bge-m3}")
    private String remoteModel;

    @Value("${embedding.service.strict:false}")
    private boolean strictRemote;

    @Value("${embedding.vector-dimension:1024}")
    private int vectorDimension;

    public ChunkEmbeddingService(LocalHashEmbeddingService localHashEmbeddingService) {
        this.localHashEmbeddingService = localHashEmbeddingService;
    }

    @PostConstruct
    public void logConfig() {
        log.info(
                "Embedding config loaded: remoteEnabled={}, strictRemote={}, remoteUrl={}, remoteModel={}, vectorDimension={}",
                remoteEnabled,
                strictRemote,
                remoteUrl,
                remoteModel,
                vectorDimension
        );
    }

    public EmbeddingVector embed(String text) {
        if (remoteEnabled && remoteUrl != null && !remoteUrl.isBlank()) {
            try {
                EmbeddingVector vector = callRemoteEmbedding(text == null ? "" : text);
                if (vector != null && vector.values().length > 0) {
                    return ensureVectorDimension(vector);
                }
            } catch (RuntimeException ex) {
                log.warn("Remote embedding failed, fallback to local hash embedding. cause={}", ex.getMessage());
                if (strictRemote) {
                    throw new IllegalStateException("Remote embedding service failed in strict mode", ex);
                }
            }
        }
        return ensureVectorDimension(localHashEmbeddingService.embed(text));
    }

    public List<EmbeddingVector> embedBatch(List<String> texts, int batchSize) {
        if (texts == null || texts.isEmpty()) {
            return List.of();
        }
        int effectiveBatch = Math.max(batchSize, 1);
        List<EmbeddingVector> output = new ArrayList<>(texts.size());
        List<String> pending = new ArrayList<>(effectiveBatch);

        for (String text : texts) {
            pending.add(text == null ? "" : text);
            if (pending.size() >= effectiveBatch) {
                output.addAll(embedBatchInternal(pending));
                pending.clear();
            }
        }
        if (!pending.isEmpty()) {
            output.addAll(embedBatchInternal(pending));
        }
        return output;
    }

    private List<EmbeddingVector> embedBatchInternal(List<String> texts) {
        if (remoteEnabled && remoteBatchUrl != null && !remoteBatchUrl.isBlank()) {
            try {
                List<EmbeddingVector> vectors = callRemoteEmbeddingBatch(texts);
                if (!vectors.isEmpty()) {
                    return vectors.stream().map(this::ensureVectorDimension).toList();
                }
            } catch (RuntimeException ex) {
                log.warn("Remote batch embedding failed, fallback to local hash embedding. cause={}", ex.getMessage());
                if (strictRemote) {
                    throw new IllegalStateException("Remote embedding service failed in strict mode", ex);
                }
            }
        }

        List<EmbeddingVector> fallback = new ArrayList<>(texts.size());
        for (String text : texts) {
            fallback.add(ensureVectorDimension(localHashEmbeddingService.embed(text)));
        }
        return fallback;
    }

    private EmbeddingVector callRemoteEmbedding(String text) {
        Map<String, Object> req = new HashMap<>();
        req.put("text", text);
        req.put("model", remoteModel);

        Map<?, ?> response;
        try {
            response = restTemplate.postForObject(remoteUrl, req, Map.class);
        } catch (RestClientException ex) {
            throw new IllegalStateException("Remote embedding service call failed", ex);
        }
        if (response == null) {
            throw new IllegalStateException("Remote embedding response is empty");
        }

        Object vectorObj = response.get("vector");
        if (!(vectorObj instanceof List<?> list) || list.isEmpty()) {
            throw new IllegalStateException("Remote embedding response does not contain valid vector field");
        }

        double[] values = new double[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            if (!(item instanceof Number n)) {
                throw new IllegalStateException("Remote embedding vector contains non-numeric value");
            }
            values[i] = n.doubleValue();
        }

        Object modelObj = response.get("model");
        String modelName = modelObj == null ? remoteModel : String.valueOf(modelObj);
        return new EmbeddingVector(modelName, values);
    }

    private List<EmbeddingVector> callRemoteEmbeddingBatch(List<String> texts) {
        Map<String, Object> req = new HashMap<>();
        req.put("texts", texts);
        req.put("model", remoteModel);

        Map<?, ?> response;
        try {
            response = restTemplate.postForObject(remoteBatchUrl, req, Map.class);
        } catch (RestClientException ex) {
            throw new IllegalStateException("Remote embedding batch service call failed", ex);
        }
        if (response == null) {
            throw new IllegalStateException("Remote embedding batch response is empty");
        }

        Object vectorsObj = response.get("vectors");
        if (!(vectorsObj instanceof List<?> vectors) || vectors.isEmpty()) {
            throw new IllegalStateException("Remote embedding batch response does not contain valid vectors field");
        }

        Object modelObj = response.get("model");
        String modelName = modelObj == null ? remoteModel : String.valueOf(modelObj);
        List<EmbeddingVector> output = new ArrayList<>(vectors.size());

        for (Object vectorObj : vectors) {
            if (!(vectorObj instanceof List<?> list) || list.isEmpty()) {
                throw new IllegalStateException("Remote embedding batch response contains invalid vector item");
            }
            double[] values = new double[list.size()];
            for (int i = 0; i < list.size(); i++) {
                Object item = list.get(i);
                if (!(item instanceof Number n)) {
                    throw new IllegalStateException("Remote embedding batch vector contains non-numeric value");
                }
                values[i] = n.doubleValue();
            }
            output.add(new EmbeddingVector(modelName, values));
        }
        return output;
    }

    private EmbeddingVector ensureVectorDimension(EmbeddingVector vector) {
        if (vector == null || vector.values() == null) {
            throw new IllegalStateException("Embedding vector is null");
        }
        int expected = Math.max(vectorDimension, 1);
        double[] values = vector.values();
        if (values.length == expected) {
            return vector;
        }

        log.warn(
                "Embedding dimension mismatch detected: model={}, actualDim={}, expectedDim={}, auto-resize applied",
                vector.modelName(),
                values.length,
                expected
        );
        double[] resized = new double[expected];
        System.arraycopy(values, 0, resized, 0, Math.min(values.length, expected));
        normalize(resized);
        return new EmbeddingVector(vector.modelName(), resized);
    }

    private void normalize(double[] values) {
        double sum = 0.0;
        for (double value : values) {
            sum += value * value;
        }
        double norm = Math.sqrt(sum);
        if (norm <= 1e-9) {
            return;
        }
        for (int i = 0; i < values.length; i++) {
            values[i] /= norm;
        }
    }

    public record EmbeddingVector(String modelName, double[] values) {
    }
}
