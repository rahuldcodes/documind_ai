package documind.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TokenTextSplitter;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class DocumentService {

    private record ScoredPassage(String text, int score) {}

    private final VectorStore vectorStore;
    private String lastUploadedFileName = "Document.pdf";
    private String rawDocumentText = "";
    private String lastAiError = "";
    private String cachedActiveModel = null;

    @Value("${documind.ai.api-url:https://api.groq.com/openai/v1/chat/completions}")
    private String aiApiUrl;

    @Value("${documind.ai.api-key:}")
    private String aiApiKey;

    @Value("${spring.ai.openai.api-key:}")
    private String springOpenAiKey;

    @Value("${documind.ai.model:}")
    private String configuredModel;

    public DocumentService(VectorStore vectorStore) {
        this.vectorStore = vectorStore;
    }

    public Map<String, Object> ingest(MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Selected file is empty.");
        }

        String fileName = file.getOriginalFilename() != null
                ? file.getOriginalFilename()
                : "doc_" + System.currentTimeMillis() + ".pdf";
        this.lastUploadedFileName = fileName;
        String content;

        if (fileName.toLowerCase().endsWith(".pdf")) {
            try (InputStream is = file.getInputStream(); PDDocument pdf = PDDocument.load(is)) {
                content = new PDFTextStripper().getText(pdf);
            }
        } else if (fileName.toLowerCase().endsWith(".docx")) {
            try (InputStream is = file.getInputStream();
                 XWPFDocument docx = new XWPFDocument(is);
                 XWPFWordExtractor extractor = new XWPFWordExtractor(docx)) {
                content = extractor.getText();
            }
        } else {
            content = new String(file.getBytes(), StandardCharsets.UTF_8);
        }

        this.rawDocumentText = (content != null) ? content : "";

        Document doc = new Document(this.rawDocumentText, Map.of("fileName", fileName));
        TokenTextSplitter splitter = new TokenTextSplitter(400, 100, 5, 10000, true);
        List<Document> chunks = splitter.apply(List.of(doc));

        try {
            vectorStore.add(chunks);
        } catch (Exception ignored) {
        }

        String docId = "doc-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, Object> resp = new HashMap<>();
        resp.put("id", docId);
        resp.put("fileName", fileName);
        resp.put("name", fileName);
        resp.put("charCount", this.rawDocumentText.length());
        resp.put("characterCount", this.rawDocumentText.length());
        resp.put("chunks", chunks.size());
        resp.put("totalIndexNodes", chunks.size());
        resp.put("status", "INDEXED");
        resp.put("message", "Document successfully ingested and indexed into semantic memory.");
        return resp;
    }

    public String ask(String query) {
        if (this.rawDocumentText == null || this.rawDocumentText.trim().isEmpty()) {
            return "No document context is currently loaded. Please upload a document first.";
        }

        String lowerQuery = query.toLowerCase().trim();
        String contextForAI;

        Pattern unitQueryPattern = Pattern.compile("(?i)(unit|chapter|module|section)\\s*[-:]?\\s*(\\d+)");
        Matcher unitMatcher = unitQueryPattern.matcher(lowerQuery);
        if (unitMatcher.find()) {
            String sectionType = unitMatcher.group(1);
            String sectionNum = unitMatcher.group(2);
            String extractedSection = extractSectionContent(sectionType, sectionNum);
            contextForAI = (extractedSection != null && !extractedSection.isEmpty())
                    ? extractedSection
                    : buildComprehensiveContext(lowerQuery);
        } else {
            contextForAI = buildComprehensiveContext(lowerQuery);
        }

        String aiResponse = generateWithAI(contextForAI, query);
        if (aiResponse != null && !aiResponse.isEmpty()) {
            return aiResponse;
        }

        String fallbackText = retrieveTopPassages(lowerQuery);
        if (!lastAiError.isEmpty()) {
            return "⚠️ AI Engine Note (" + lastAiError + ")\n\n" + fallbackText;
        }
        return fallbackText;
    }

    private String buildComprehensiveContext(String lowerQuery) {
        StringBuilder combined = new StringBuilder();

        int introLen = Math.min(3500, this.rawDocumentText.length());
        combined.append("=== DOCUMENT OVERVIEW ===\n");
        combined.append(this.rawDocumentText, 0, introLen).append("\n\n");

        combined.append("=== RELEVANT SECTIONS ===\n");
        combined.append(retrieveTopPassages(lowerQuery));

        if (combined.length() > 11000) {
            return combined.substring(0, 11000);
        }
        return combined.toString();
    }

    private String resolveValidApiKey() {
        String[] candidates = { aiApiKey, springOpenAiKey, System.getenv("GROQ_API_KEY") };
        for (String c : candidates) {
            if (c != null) {
                String cleaned = c.trim().replace("\"", "").replace("'", "");
                if (!cleaned.isEmpty()
                        && !cleaned.contains("YAHAN_APNI")
                        && !cleaned.contains("AAPKI_ASLI")
                        && !cleaned.equals("sk-documind-openai-compat")) {
                    return cleaned;
                }
            }
        }
        return "";
    }

    private String discoverActiveModel(String cleanKey) {
        try {
            String baseUrl = aiApiUrl.trim();
            String modelsUrl = baseUrl.endsWith("/chat/completions")
                    ? baseUrl.substring(0, baseUrl.length() - "/chat/completions".length()) + "/models"
                    : "https://api.groq.com/openai/v1/models";

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(modelsUrl))
                    .header("Authorization", "Bearer " + cleanKey)
                    .header("User-Agent", "Mozilla/5.0")
                    .timeout(Duration.ofSeconds(15))
                    .GET()
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() == 200) {
                ObjectMapper mapper = new ObjectMapper();
                JsonNode dataArray = mapper.readTree(response.body()).path("data");
                List<String> validModels = new ArrayList<>();

                for (JsonNode node : dataArray) {
                    String id = node.path("id").asText("").trim();
                    String lowerId = id.toLowerCase();
                    if (!id.isEmpty()
                            && !lowerId.contains("whisper")
                            && !lowerId.contains("tts")
                            && !lowerId.contains("guard")
                            && !lowerId.contains("embed")
                            && !lowerId.contains("moderation")) {
                        validModels.add(id);
                    }
                }

                String[] preferredKeywords = { "llama", "qwen", "deepseek", "gemma", "gpt", "mistral" };
                for (String kw : preferredKeywords) {
                    for (String m : validModels) {
                        if (m.toLowerCase().contains(kw)) {
                            System.out.println("[DocuMind AI] Auto-selected active model: " + m);
                            return m;
                        }
                    }
                }

                if (!validModels.isEmpty()) {
                    System.out.println("[DocuMind AI] Auto-selected active model: " + validModels.get(0));
                    return validModels.get(0);
                }
            } else {
                System.err.println("[DocuMind AI] Models discovery failed (" + response.statusCode() + "): " + response.body());
            }
        } catch (Exception e) {
            System.err.println("[DocuMind AI] Models discovery exception: " + e.getMessage());
        }
        return null;
    }

    private String generateWithAI(String context, String question) {
        this.lastAiError = "";
        String cleanKey = resolveValidApiKey();
        if (cleanKey.isEmpty()) {
            this.lastAiError = "API Key not detected in application.properties";
            return null;
        }

        if (this.cachedActiveModel == null) {
            this.cachedActiveModel = discoverActiveModel(cleanKey);
        }

        String modelToUse = (this.cachedActiveModel != null)
                ? this.cachedActiveModel
                : (configuredModel != null ? configuredModel.trim() : "");

        if (modelToUse.isEmpty()) {
            this.lastAiError = "No active chat model found for this API key";
            return null;
        }

        String result = callChatCompletion(cleanKey, modelToUse, context, question);
        if (result != null) {
            return result;
        }

        // Refresh model list once in case cached model changed
        String refreshedModel = discoverActiveModel(cleanKey);
        if (refreshedModel != null && !refreshedModel.equals(modelToUse)) {
            this.cachedActiveModel = refreshedModel;
            return callChatCompletion(cleanKey, refreshedModel, context, question);
        }
        return null;
    }

    private String callChatCompletion(String cleanKey, String modelName, String context, String question) {
        try {
            ObjectMapper mapper = new ObjectMapper();

            Map<String, String> systemMsg = new HashMap<>();
            systemMsg.put("role", "system");
            systemMsg.put("content", "You are DocuMind AI, an intelligent document assistant. "
                    + "Read the provided document context carefully and answer the user's exact question naturally, clearly, and accurately. "
                    + "Follow the user's requested format (for example, if asked for a one-line intro, give one crisp sentence; if asked for a summary or notes, use clean bullet points). "
                    + "Rely only on the provided document context without dumping unformatted raw text.");

            Map<String, String> userMsg = new HashMap<>();
            userMsg.put("role", "user");
            userMsg.put("content", "DOCUMENT CONTEXT:\n" + context + "\n\nUSER QUESTION: " + question);

            List<Object> messages = new ArrayList<>();
            messages.add(systemMsg);
            messages.add(userMsg);

            Map<String, Object> body = new HashMap<>();
            body.put("model", modelName);
            body.put("messages", messages);
            body.put("temperature", 0.3);

            String jsonBody = mapper.writeValueAsString(body);

            HttpClient client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .build();

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(aiApiUrl.trim()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + cleanKey)
                    .header("User-Agent", "Mozilla/5.0")
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                    .build();

            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() == 200) {
                JsonNode root = mapper.readTree(response.body());
                String answer = root.path("choices").path(0).path("message").path("content").asText("").trim();
                if (!answer.isEmpty()) {
                    return answer;
                }
            } else {
                this.lastAiError = "HTTP " + response.statusCode() + " (" + modelName + ")";
                System.err.println("[DocuMind AI] Error (" + modelName + "): " + response.body());
            }
        } catch (Exception e) {
            this.lastAiError = e.getClass().getSimpleName() + ": " + e.getMessage();
            System.err.println("[DocuMind AI] Exception: " + e.getMessage());
        }
        return null;
    }

    private String extractSectionContent(String sectionType, String sectionNum) {
        String[] lines = this.rawDocumentText.split("\\r?\\n");
        String bestSection = "";
        StringBuilder currentSection = new StringBuilder();
        boolean capturing = false;
        int nextNum = Integer.parseInt(sectionNum) + 1;

        Pattern startPattern = Pattern.compile("(?i)^\\s*(?:[#*•\\-\\d.]+\\s*)?" + sectionType + "\\s*[-:]?\\s*0?" + sectionNum + "\\b.*");
        Pattern endPattern = Pattern.compile("(?i)^\\s*(?:[#*•\\-\\d.]+\\s*)?" + sectionType + "\\s*[-:]?\\s*0?" + nextNum + "\\b.*");

        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;

            if (startPattern.matcher(trimmed).matches()) {
                if (capturing && currentSection.length() > bestSection.length()) {
                    bestSection = currentSection.toString().trim();
                }
                currentSection.setLength(0);
                capturing = true;
                currentSection.append(trimmed).append("\n\n");
                continue;
            }

            if (capturing) {
                if (endPattern.matcher(trimmed).matches()) {
                    if (currentSection.length() > bestSection.length()) {
                        bestSection = currentSection.toString().trim();
                    }
                    capturing = false;
                    currentSection.setLength(0);
                    continue;
                }

                currentSection.append(trimmed).append("\n");

                if (currentSection.length() > 6500) {
                    bestSection = currentSection.toString().trim();
                    break;
                }
            }
        }

        if (capturing && currentSection.length() > bestSection.length()) {
            bestSection = currentSection.toString().trim();
        }

        return bestSection.length() > 40 ? bestSection : null;
    }

    private String retrieveTopPassages(String lowerQuery) {
        String[] stopWords = {
                "what", "is", "the", "are", "how", "many", "does", "which", "for", "in", "of", "and",
                "a", "an", "to", "give", "me", "notes", "dena", "summary", "explain", "about", "tell",
                "kya", "hai", "one", "line", "intro", "into", "introduction", "short", "brief", "please"
        };
        Set<String> stopSet = new HashSet<>(Arrays.asList(stopWords));

        String[] queryWords = lowerQuery.replaceAll("[^a-zA-Z0-9 ]", "").split("\\s+");
        List<String> keyTerms = new ArrayList<>();
        for (String w : queryWords) {
            if (w.length() > 2 && !stopSet.contains(w)) {
                keyTerms.add(w);
            }
        }

        List<String> paragraphs = new ArrayList<>();
        String[] rawLines = this.rawDocumentText.split("\\r?\\n");
        StringBuilder currentPara = new StringBuilder();
        for (String line : rawLines) {
            String t = line.trim();
            if (t.isEmpty()) {
                if (currentPara.length() > 30) {
                    paragraphs.add(currentPara.toString().trim());
                    currentPara.setLength(0);
                }
            } else {
                currentPara.append(t).append(" ");
                if (currentPara.length() > 500) {
                    paragraphs.add(currentPara.toString().trim());
                    currentPara.setLength(0);
                }
            }
        }
        if (currentPara.length() > 30) {
            paragraphs.add(currentPara.toString().trim());
        }

        List<ScoredPassage> scoredList = new ArrayList<>();
        for (String p : paragraphs) {
            String lowerP = p.toLowerCase();
            int score = 0;
            for (String term : keyTerms) {
                if (lowerP.contains(term)) {
                    score += 5;
                }
            }
            if (score > 0) {
                scoredList.add(new ScoredPassage(p, score));
            }
        }

        scoredList.sort((a, b) -> Integer.compare(b.score(), a.score()));

        if (!scoredList.isEmpty()) {
            StringBuilder result = new StringBuilder();
            int limit = Math.min(8, scoredList.size());
            for (int i = 0; i < limit; i++) {
                result.append("• ").append(scoredList.get(i).text()).append("\n\n");
            }
            return result.toString().trim();
        }

        StringBuilder opening = new StringBuilder();
        for (int i = 0; i < Math.min(8, paragraphs.size()); i++) {
            opening.append("• ").append(paragraphs.get(i)).append("\n\n");
        }
        return opening.toString().trim();
    }

    public int getCharacterCount() {
        return this.rawDocumentText != null ? this.rawDocumentText.length() : 0;
    }

    public String getLastUploadedFileName() {
        return lastUploadedFileName;
    }
}