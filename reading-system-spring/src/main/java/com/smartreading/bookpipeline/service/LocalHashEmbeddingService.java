package com.smartreading.bookpipeline.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class LocalHashEmbeddingService {

    private static final Pattern TOKEN_PATTERN = Pattern.compile("[\\p{IsHan}]|[A-Za-z0-9]+");

    @Value("${embedding.local.dimension:1024}")
    private int dimension;

    @Value("${embedding.local.model:hash-embedding-v1}")
    private String localModel;

    public ChunkEmbeddingService.EmbeddingVector embed(String text) {
        double[] vector = new double[Math.max(dimension, 16)];
        if (text == null) {
            text = "";
        }

        Matcher matcher = TOKEN_PATTERN.matcher(text.toLowerCase());
        int tokenCount = 0;
        while (matcher.find()) {
            String token = matcher.group();
            int hash = token.hashCode();
            int index = Math.floorMod(hash, vector.length);
            double value = ((hash & 1) == 0) ? 1.0 : -1.0;
            vector[index] += value;
            tokenCount++;
        }

        if (tokenCount == 0) {
            vector[0] = 1.0;
        }

        normalize(vector);
        return new ChunkEmbeddingService.EmbeddingVector(localModel, vector);
    }

    private void normalize(double[] vector) {
        double sum = 0.0;
        for (double v : vector) {
            sum += v * v;
        }
        double norm = Math.sqrt(sum);
        if (norm <= 1e-9) {
            return;
        }
        for (int i = 0; i < vector.length; i++) {
            vector[i] /= norm;
        }
    }
}
