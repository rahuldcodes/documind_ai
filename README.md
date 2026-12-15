# DocuMind AI — Enterprise Smart Document Analyzer & RAG Platform

**DocuMind AI** is a Retrieval-Augmented Generation (RAG) web application built with **Java, Spring Boot, Spring AI, and Tailwind CSS**. It allows users to upload unstructured documents (`.pdf`, `.docx`, `.txt`), index them into semantic chunks, and ask natural-language questions through an interactive conversational workspace.

---

## Key Features
- **Multi-Format Document Ingestion:** Extracts clean text from PDF (`Apache PDFBox`), Word (`Apache POI`), and plain text documents.
- **Semantic Chunking & Vector Memory:** Splits large documents into overlapping context windows using `TokenTextSplitter` and stores them in an in-memory `VectorStore`.
- **Hybrid RAG + LLM Engine:** Combines section-aware extraction and top-K passage scoring with an OpenAI-compatible Chat Completions API (featuring automatic active model discovery and an offline retrieval fallback).
- **User Authentication:** Supports account registration (`/signup`) and strict credential validation (`/login`).
- **Interactive Dark-Mode UI:** Real-time streaming response display, Markdown formatting support, document registry sidebar, and quick-action prompt templates.

---

## Architecture Flow
```text
User Uploads PDF/DOCX/TXT
        │
        ▼
Apache PDFBox / POI (Text Extraction)
        │
        ▼
TokenTextSplitter (Chunking) ──▶ In-Memory VectorStore
        │
        ▼
User Query ──▶ Section & Top-K Context Retrieval
        │
        ▼
OpenAI-Compatible LLM API (Groq / OpenAI / Ollama)
        │
        ▼
Formatted, Grounded Answer Streamed to Frontend UI
```

---

## Tech Stack
| Layer | Technologies |
| :--- | :--- |
| **Backend** | Java 21+, Spring Boot 3.3, Spring AI (`1.0.0-M3`) |
| **Document Parsing** | Apache PDFBox, Apache POI |
| **AI / LLM Integration** | OpenAI-Compatible Chat Completions API (Groq / OpenAI / Ollama) |
| **Frontend** | HTML5, Tailwind CSS, Vanilla JavaScript (ES6+), Font Awesome |
| **Build Tool** | Apache Maven |

---

## API Endpoints
| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/doc/auth/signup` | Register a new user account |
| `POST` | `/api/doc/auth/login` | Authenticate user credentials |
| `POST` | `/api/doc/upload` | Upload, parse, chunk, and index a document |
| `GET` | `/api/doc/list` | List all indexed documents with character counts |
| `GET` | `/api/doc/ask?question=...` | Query the active document via the RAG + LLM pipeline |

---

## Project Structure
```text
src/main/java/documind/ai/
├── Application.java                  # Spring Boot entry point
├── config/
│   └── AppConfig.java                # VectorStore & Embedding bean setup
├── controller/
│   └── DocumentController.java       # REST endpoints for auth, upload & Q&A
└── service/
    └── DocumentService.java          # Ingestion, chunking, retrieval & LLM orchestration
src/main/resources/
├── application.properties            # Server port & AI API configuration
└── static/
    └── index.html                    # Interactive RAG frontend interface
```

---

## Setup & Installation

### 1. Prerequisites
- JDK 21 or higher
- Apache Maven 3.9+
- An OpenAI-compatible API key (e.g., Groq or OpenAI)

### 2. Clone the Repository
```bash
git clone [https://github.com/](https://github.com/)<your-username>/documind-ai.git
cd documind-ai
```

### 3. Set Environment Variable
**Windows (PowerShell):**
```powershell
$env:DOCUMIND_API_KEY="your_api_key_here"
```
**Linux / macOS:**
```bash
export DOCUMIND_API_KEY="your_api_key_here"
```

### 4. Run the Application
```bash
mvn spring-boot:run
```
Open `http://localhost:8082` in your browser, sign in with the default credentials (`rahul` / `docmind@2026`) or create a new account, upload a document, and start querying.

---

## Author
**Rahul Kumar Dubey**  
B.Tech Computer Science & Engineering (5th Semester)