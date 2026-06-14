package com.smartreading.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Service
public class RagQaService {

    @Value("${qa.python.executable:python}")
    private String pythonExecutable;

    @Value("${qa.python.script.path:rag_qa/qa_service.py}")
    private String pythonScriptPath;

    @Value("${qa.model.root:answer_model/models/Bert}")
    private String modelRoot;

    @Value("${qa.timeout.seconds:300}")
    private long timeoutSeconds;

    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    public Map<String, Object> answer(String question, List<Map<String, Object>> contexts) {
        try {
            Map<String, Object> input = new LinkedHashMap<>();
            input.put("question", question == null ? "" : question);
            input.put("contexts", contexts == null ? List.of() : contexts);

            List<String> command = new ArrayList<>();
            command.add(pythonExecutable);
            command.add(pythonScriptPath);
            command.add("--model-root");
            command.add(modelRoot);

            ProcessBuilder pb = new ProcessBuilder(command);
            pb.environment().put("PYTHONIOENCODING", "utf-8");
            pb.environment().put("PYTHONUTF8", "1");
            pb.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = pb.start();

            try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8))) {
                writer.write(OBJECT_MAPPER.writeValueAsString(input));
                writer.flush();
            }

            String output = readProcessOutput(process);
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                return error("QA Python script execution timeout");
            }
            if (process.exitValue() != 0) {
                return error("QA Python script failed: " + output);
            }
            if (output == null || output.isBlank()) {
                return error("QA Python script returned empty output");
            }

            return OBJECT_MAPPER.readValue(output, new TypeReference<Map<String, Object>>() {});
        } catch (Exception ex) {
            return error(ex.getMessage() == null ? "QA service failed" : ex.getMessage());
        }
    }

    private String readProcessOutput(Process process) throws Exception {
        StringBuilder output = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                output.append(line).append("\n");
            }
        }
        return output.toString().trim();
    }

    private Map<String, Object> error(String message) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("success", false);
        data.put("answer", "");
        data.put("score", 0.0);
        data.put("confidence", 0.0);
        data.put("model_type", "bert_extractive_qa");
        data.put("model_path", "");
        data.put("model_f1", null);
        data.put("best_global_step", null);
        data.put("evidence", List.of());
        data.put("error", message == null ? "QA service failed" : message);
        return data;
    }
}
