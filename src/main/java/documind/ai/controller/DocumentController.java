package documind.ai.controller;
import java.util.concurrent.ExecutorService;
import documind.ai.service.DocumentService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

@RestController
@RequestMapping("/api/doc")
@CrossOrigin(origins = "*")
public class DocumentController {

    private final DocumentService documentService;
    // In-memory user database (Username -> Password)
    private static final Map<String, String> userStore = new ConcurrentHashMap<>();

    static {
        // Default accounts pehle se maujood hain
        userStore.put("rahul", "docmind@2026");
    }

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    // 1. Signup Endpoint (Naya account register karne ke liye)
    @PostMapping("/auth/signup")
    public ResponseEntity signup(@RequestBody(required = false) Map credentials) {
        if (credentials == null || !credentials.containsKey("username") || !credentials.containsKey("password")) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "Username and password are required.");
            return ResponseEntity.badRequest().body(err);
        }

        String username = String.valueOf(credentials.get("username")).trim().toLowerCase();
        String password = String.valueOf(credentials.get("password")).trim();

        if (username.isEmpty() || password.isEmpty()) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "Username or password cannot be blank.");
            return ResponseEntity.badRequest().body(err);
        }

        if (userStore.containsKey(username)) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "Username already exists. Please login.");
            return ResponseEntity.status(HttpStatus.CONFLICT).body(err);
        }

        userStore.put(username, password);

        Map<String, Object> response = new HashMap<>();
        response.put("message", "User registered successfully.");
        response.put("token", "jwt-docmind-" + UUID.randomUUID().toString());
        response.put("user", username);
        response.put("status", "AUTHENTICATED");
        return ResponseEntity.ok(response);
    }

    // 2. Login Endpoint (Strict Password Validation)
    @PostMapping("/auth/login")
    public ResponseEntity login(@RequestBody(required = false) Map credentials) {
        if (credentials == null || !credentials.containsKey("username") || !credentials.containsKey("password")) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "Username and password are required.");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(err);
        }

        String username = String.valueOf(credentials.get("username")).trim().toLowerCase();
        String password = String.valueOf(credentials.get("password")).trim();

        // Check if user exists and password strictly matches
        if (!userStore.containsKey(username) || !userStore.get(username).equals(password)) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", "Invalid username or password.");
            err.put("status", "UNAUTHORIZED");
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(err); // 401 code dega jisse login block ho
        }

        Map<String, Object> response = new HashMap<>();
        response.put("token", "jwt-docmind-" + UUID.randomUUID().toString());
        response.put("user", username);
        response.put("status", "AUTHENTICATED");
        return ResponseEntity.ok(response);
    }

    @PostMapping("/upload")
    public ResponseEntity upload(@RequestParam("file") MultipartFile file) {
        try {
            Map result = documentService.ingest(file);
            return ResponseEntity.ok(result);
        } catch (Exception e) {
            Map<String, Object> errorMap = new HashMap<>();
            errorMap.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(errorMap);
        }
    }

    @GetMapping("/ask")
    public ResponseEntity ask(@RequestParam("question") String question) {
        try {
            String answer = documentService.ask(question);
            Map<String, Object> response = new HashMap<>();
            response.put("answer", answer);
            response.put("source", documentService.getLastUploadedFileName());
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            Map<String, Object> errorMap = new HashMap<>();
            errorMap.put("error", e.getMessage());
            return ResponseEntity.internalServerError().body(errorMap);
        }
    }

    @GetMapping("/list")
    public ResponseEntity list() {
        Map<String, Object> doc = new HashMap<>();
        doc.put("id", "doc-active-1");
        doc.put("name", documentService.getLastUploadedFileName());
        doc.put("fileName", documentService.getLastUploadedFileName());
        doc.put("charCount", documentService.getCharacterCount());
        doc.put("characterCount", documentService.getCharacterCount());
        doc.put("sizeKb", Math.max(1, documentService.getCharacterCount() / 1024));
        doc.put("isActive", true);
        return ResponseEntity.ok(Collections.singletonList(doc));
    }

    @GetMapping("/stream")
    public ResponseBodyEmitter stream(@RequestParam("question") String question) {
        ResponseBodyEmitter emitter = new ResponseBodyEmitter(60000L);
        ExecutorService executor = Executors.newSingleThreadExecutor();
        executor.submit(() -> {
            try {
                String fullAnswer = documentService.ask(question);
                String[] words = fullAnswer.split(" ");
                for (String word : words) {
                    emitter.send(word + " ");
                    Thread.sleep(25);
                }
                emitter.complete();
            } catch (Exception e) {
                emitter.completeWithError(e);
            } finally {
                executor.shutdown();
            }
        });
        return emitter;
    }
    }
