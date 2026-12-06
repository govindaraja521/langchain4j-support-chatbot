# Aurum AI — Support Chatbot with Guardrails

> **LangChain4j 0.36 · Spring Boot 3.3 · OpenAI GPT-4o-mini · RAG Pipeline**

---

## What Is This?

A **production skeleton for a document-grounded support chatbot**. You feed it documents (PDFs, URLs, text articles) — it answers questions strictly from those documents. It never uses general AI knowledge, never guesses, and never answers from sources you haven't provided.

```
You upload a PDF / paste a URL / paste text
         ↓
Text extracted → split into chunks → embedded → saved to disk
         ↓
User asks a question → relevant chunks retrieved → LLM answers from those chunks only
```

### Three core behaviours

**1. Source-grounded answers (RAG)**
Every answer comes from your uploaded documents. If the answer isn't in your documents, the bot says so and flags for human handoff — it does not make anything up.

**2. Two-layer guardrails**
Unsafe input is blocked before reaching the LLM. Unsafe or low-confidence output is blocked before reaching the user.

**3. Human handoff**
When the bot finds no relevant content to answer from, it returns `handoffRequired: true` instead of guessing — ready to plug into Zendesk, Slack, or any ticketing system.

---

## Table of Contents

1. [How the System Works — Big Picture](#1-how-the-system-works--big-picture)
2. [Document Ingestion Flow](#2-document-ingestion-flow)
3. [Chat Request Flow](#3-chat-request-flow)
4. [Guardrail Decision Tree](#4-guardrail-decision-tree)
5. [RAG — How Questions Get Answered](#5-rag--how-questions-get-answered)
6. [What the Bot Can and Cannot Answer](#6-what-the-bot-can-and-cannot-answer)
7. [Component Class Diagram](#7-component-class-diagram)
8. [Package Structure](#8-package-structure)
9. [Quick Start](#9-quick-start)
10. [API Reference](#10-api-reference)
11. [Chat UI Guide](#11-chat-ui-guide)
12. [Configuration Reference](#12-configuration-reference)
13. [Swapping the Vector Store](#13-swapping-the-vector-store)
14. [Extending the System](#14-extending-the-system)

---

## 1. How the System Works — Big Picture

```mermaid
flowchart TB
    subgraph USER["👤 User"]
        U1([Open Browser\nlocalhost:8083])
    end

    subgraph UI["🖥️ Aurum AI — Browser UI"]
        T1([Chat Tab])
        T2([Ingest Document Tab])
    end

    subgraph API["⚙️ Spring Boot API — Port 8083"]
        C1[ChatController\nPOST /api/chat]
        C2[DocumentController\nPOST /api/documents/ingest\nPOST /api/documents/upload\nPOST /api/documents/ingest-url\nDELETE /api/documents/clear]
    end

    subgraph PIPELINE["🔄 Processing Pipeline"]
        P1[ChatService\nOrchestrator]
        P2[DocumentIngestionService\nText → Chunks → Embeddings + BM25]
    end

    subgraph GUARDRAILS["🛡️ Guardrails"]
        G1[InputGuardrail\nCheck before LLM]
        G2[OutputGuardrail\nCheck after LLM]
    end

    subgraph RETRIEVAL["🔍 Hybrid Retrieval — RetrievalService"]
        RS[RetrievalService\nVector + BM25 → RRF fusion\nPre-LLM relevance gate]
        R3[(Vector Store\nInMemoryEmbeddingStore)]
        BM[(BM25Index\nKeyword index)]
    end

    subgraph RAG["🧠 RAG Engine — LangChain4j"]
        R1[SupportAssistant\n@AiService]
        R2[ContentRetriever\nHybrid top-k chunks]
    end

    subgraph OPENAI["☁️ OpenAI API"]
        O1[gpt-4o-mini\nChat Model]
        O2[text-embedding-3-small\nEmbedding Model]
    end

    U1 --> UI
    T1 -->|POST /api/chat| C1
    T2 -->|POST /api/documents/upload\nPOST /api/documents/ingest\nPOST /api/documents/ingest-url\nDELETE /api/documents/clear| C2

    C1 --> P1
    C2 --> P2

    P1 --> G1
    G1 -->|PASS| RS
    G1 -->|BLOCK| C1
    RS -->|score ≥ threshold| R1
    RS -->|score below threshold| C1

    R1 --> R2
    R2 --> R3
    R2 --> BM
    R3 -->|vector hits| R2
    BM -->|keyword hits| R2
    R1 --> O1
    O1 -->|answer| R1
    R1 --> G2
    G2 -->|PASS| C1
    G2 -->|BLOCK / HANDOFF| C1

    P2 --> O2
    O2 -->|vectors| R3
    P2 -->|tokens| BM

    style USER fill:#ede9ff,stroke:#6c63ff
    style UI fill:#f0f9ff,stroke:#0369a1
    style GUARDRAILS fill:#fef3c7,stroke:#d97706
    style RETRIEVAL fill:#e0f2fe,stroke:#0369a1
    style RAG fill:#dcfce7,stroke:#16a34a
    style OPENAI fill:#f1f5f9,stroke:#64748b
```

---

## 2. Document Ingestion Flow

This is how your PDF, URL, or text gets turned into searchable knowledge.

```mermaid
flowchart LR
    subgraph INPUT["📥 Three Ways to Ingest"]
        A1([📄 Upload PDF / DOC / TXT\nDrag and drop in UI])
        A2([🔗 Paste a URL\nServer fetches the page])
        A3([📝 Paste Text\nManual form in UI])
    end

    subgraph EXTRACT["🔍 Text Extraction"]
        B1[Apache Tika\nExtracts text from file]
        B2[Java HttpClient\nFetches page content\nTika extracts text from HTML]
        B3[Raw text from paste]
    end

    subgraph SPLIT["✂️ Chunking"]
        C[DocumentSplitter\nRecursive split\n500 tokens per chunk\n50 token overlap]
    end

    subgraph EMBED["🔢 Embedding"]
        D[OpenAI\ntext-embedding-3-small\nConverts each chunk to a vector]
    end

    subgraph STORE["💾 Storage"]
        E[(InMemoryEmbeddingStore\nVectors + text in memory)]
        F[📁 data/embedding-store.json\nPersisted to disk after every ingest\nLoaded back on app restart]
    end

    A1 --> B1
    A2 --> B2
    A3 --> B3
    B1 --> C
    B2 --> C
    B3 --> C
    C --> D
    D --> E
    E --> F

    style INPUT   fill:#ede9ff,stroke:#6c63ff
    style EXTRACT fill:#fef3c7,stroke:#d97706
    style SPLIT   fill:#f0f9ff,stroke:#0369a1
    style EMBED   fill:#dcfce7,stroke:#16a34a
    style STORE   fill:#e0f2fe,stroke:#0369a1
    style F       fill:#dcfce7,stroke:#16a34a
```

**What happens step by step:**

| Step | PDF Upload | URL Fetch | Text Paste |
|---|---|---|---|
| Input | Multipart file | Public URL string | Plain text |
| Extraction | Apache Tika reads file bytes | HttpClient fetches page, Tika strips HTML | Used as-is |
| Split | 500-token chunks, 50 overlap | Same | Same |
| Embed | OpenAI `text-embedding-3-small` | Same | Same |
| Store | In-memory + saved to disk | Same | Same |
| Survives restart? | ✅ Yes — loaded from disk | ✅ Yes | ✅ Yes |

> ⚠️ **Scanned PDFs** (photos saved as PDF) contain no selectable text — Tika cannot extract from them. Only digital/text-based PDFs work.
>
> ⚠️ **JavaScript-rendered pages** (SPAs, paywalled Substack posts) may return limited content — the server fetches raw HTML only, not JS-rendered output.

---

## 3. Chat Request Flow

This is exactly what happens from the moment you type a message to when you see the answer.

```mermaid
sequenceDiagram
    actor User
    participant UI as 🖥️ Aurum AI UI
    participant CC as ChatController
    participant CS as ChatService
    participant IG as 🛡️ InputGuardrail
    participant RS as 🔍 RetrievalService
    participant VS as 💾 Vector Store
    participant BM as 📋 BM25Index
    participant SA as 🧠 SupportAssistant
    participant LLM as ☁️ OpenAI LLM
    participant OG as 🛡️ OutputGuardrail

    User->>UI: Types a question
    UI->>CC: POST /api/chat { sessionId, message }
    CC->>CS: chat(request)

    Note over CS,IG: ── STEP 1: Check the input ──
    CS->>IG: check(userMessage)

    alt 🔴 Prompt injection detected
        IG-->>CS: BLOCK
        CS-->>UI: blocked:true · "Prompt injection detected"
        UI-->>User: 🔴 Red blocked badge
    else 🔴 Off-topic keyword
        IG-->>CS: BLOCK
        CS-->>UI: blocked:true · "Unrelated topic"
        UI-->>User: 🔴 Red blocked badge
    else ⚠️ PII in question
        IG-->>CS: WARN — passes through
    else ✅ Clean input
        IG-->>CS: PASS
    end

    Note over CS,RS: ── STEP 2: Hybrid relevance gate ──
    CS->>RS: bestScore(userMessage)
    RS->>VS: vector search (topK×2 candidates)
    RS->>BM: BM25 keyword search (topK×2 candidates)
    VS-->>RS: ranked vector hits
    BM-->>RS: ranked keyword hits
    Note over RS: RRF fusion → sort → topK
    RS-->>CS: bestVectorScore

    alt 🟡 Score below threshold (0.6)
        CS-->>UI: noContent response
        UI-->>User: 🟡 No relevant content found
    end

    Note over SA,VS: ── STEP 3: Retrieve context for LLM ──
    CS->>SA: chat(sessionId, message)
    SA->>VS: hybrid search via ContentRetriever
    SA->>BM: hybrid search via ContentRetriever
    VS-->>SA: fused top-k chunks
    BM-->>SA: fused top-k chunks

    Note over SA,LLM: ── STEP 4: Generate answer ──
    SA->>LLM: SystemPrompt + Session Memory\n+ Fused Chunks + Question
    LLM-->>SA: answer (grounded in chunks only)
    SA-->>CS: llmAnswer

    Note over CS,OG: ── STEP 5: Check the output ──
    CS->>OG: check(llmAnswer)

    alt 🔴 PII in answer (credit card / SSN)
        OG-->>CS: BLOCK
        CS-->>UI: blocked:true · "Sensitive data removed"
        UI-->>User: 🔴 Red blocked badge
    else 🟡 Low-confidence handoff phrase
        OG-->>CS: HANDOFF
        CS-->>UI: handoffRequired:true + answer
        UI-->>User: 🟡 Yellow handoff badge
    else ✅ Clean answer
        OG-->>CS: PASS
        CS-->>UI: answer text
        UI-->>User: 🟣 Purple answer bubble
    end
```

---

## 4. Guardrail Decision Tree

Two guardrails run on every message — one before the LLM, one after.

```mermaid
flowchart TD
    START([💬 User Message]) --> IG

    subgraph INPUT_GUARD["🛡️ InputGuardrail — runs BEFORE LLM"]
        IG{Check input}
        IG -->|Injection pattern detected\nignore instructions / jailbreak\nact as / disregard| IB[🔴 BLOCK\nPrompt injection]
        IG -->|Off-topic keyword\nlottery / casino / gambling\nstock price / bitcoin price| OB[🔴 BLOCK\nOff-topic request]
        IG -->|PII detected\ncredit card / SSN number| PW[⚠️ WARN\nPasses through\nLogged for review]
        IG -->|Clean message| PASS1[✅ PASS\nTo LLM]
        PW --> PASS1
    end

    PASS1 --> LLM

    subgraph LLM_BOX["🧠 RAG + LLM"]
        LLM[SupportAssistant\nRetrieves chunks → generates answer]
    end

    LLM --> OG

    subgraph OUTPUT_GUARD["🛡️ OutputGuardrail — runs AFTER LLM"]
        OG{Check output}
        OG -->|PII in response\ncredit card / SSN leaked| OGB[🔴 BLOCK\nSensitive data removed]
        OG -->|Exact handoff phrase\ni'm not sure – let me connect\nyou with a human agent| HO[🟡 HANDOFF\nhandoffRequired: true]
        OG -->|Clean answer| PASS2[✅ PASS\nAnswer delivered]
    end

    IB  --> RB([ChatResponse\nblocked: true])
    OB  --> RB
    OGB --> RB
    HO  --> RH([ChatResponse\nhandoffRequired: true])
    PASS2 --> RA([ChatResponse\nanswer: text ✅])

    style IB   fill:#fee2e2,stroke:#dc2626,color:#dc2626
    style OB   fill:#fee2e2,stroke:#dc2626,color:#dc2626
    style OGB  fill:#fee2e2,stroke:#dc2626,color:#dc2626
    style PW   fill:#fef3c7,stroke:#d97706,color:#d97706
    style HO   fill:#fef3c7,stroke:#d97706,color:#d97706
    style PASS1 fill:#dcfce7,stroke:#16a34a,color:#16a34a
    style PASS2 fill:#dcfce7,stroke:#16a34a,color:#16a34a
    style RB   fill:#fee2e2,stroke:#dc2626
    style RH   fill:#fef3c7,stroke:#d97706
    style RA   fill:#ede9ff,stroke:#6c63ff
```

---

## 5. RAG — How Questions Get Answered

This diagram shows exactly why the bot only answers from your documents.

```mermaid
flowchart TD
    subgraph QUERY["❓ Step 1 — Embed the Question"]
        Q([User asks a question])
        QE[OpenAI Embedding Model\nConverts question into a vector]
        Q --> QE
    end

    subgraph HYBRID["🔍 Step 2 — Hybrid Search"]
        direction LR
        VS[Vector Search\nCosine similarity\ntopK×2 candidates]
        BM[BM25 Keyword Search\nTerm frequency + IDF\ntopK×2 candidates]
        RRF[RRF Fusion\nα=bm25Weight · k=60\nScore = α÷60+bRank + 1-α÷60+vRank]
        QE --> VS
        QE --> BM
        VS -->|ranked vector hits| RRF
        BM -->|ranked keyword hits| RRF
    end

    subgraph GATE["🚦 Step 3 — Relevance Gate"]
        RRF --> BEST[Best vector score\nfrom fused results]
        BEST -->|score ≥ 0.6| PASS[✅ Proceed to LLM]
        BEST -->|score below 0.6| SKIP[🟡 Skip LLM\nReturn noContent]
    end

    subgraph STORE["💾 Your Ingested Documents"]
        D1[Chunk A · vScore 0.92 ✅\nHighly relevant]
        D2[Chunk B · vScore 0.87 ✅\nHighly relevant — BM25 boosted]
        D3[Chunk C · vScore 0.71 ✅\nRelevant]
        D4[Chunk D · vScore 0.21 ❌\nBelow threshold — excluded]
    end

    RRF --> D1
    RRF --> D2
    RRF --> D3
    RRF --> D4

    subgraph PROMPT["🧠 Step 4 — Build LLM Prompt"]
        PR[System instruction + Session memory\n+ Fused chunks A, B, C\n+ User question\nSent to OpenAI gpt-4o-mini]
    end

    D1 --> PROMPT
    D2 --> PROMPT
    D3 --> PROMPT

    subgraph RESULT["✅ Step 5 — Grounded Answer"]
        AN([Answer with source citation\nOnly from chunks A, B, C])
    end

    PROMPT --> AN

    style QUERY   fill:#ede9ff,stroke:#6c63ff
    style HYBRID  fill:#f0f9ff,stroke:#0369a1
    style GATE    fill:#fef3c7,stroke:#d97706
    style STORE   fill:#e0f2fe,stroke:#0369a1
    style PROMPT  fill:#f8fafc,stroke:#94a3b8
    style RESULT  fill:#dcfce7,stroke:#16a34a
    style D4      fill:#fee2e2,stroke:#dc2626
    style SKIP    fill:#fef3c7,stroke:#d97706
```

**The key rule — the LLM only sees the retrieved chunks, not your whole document library or its own training data.**

| Situation | What happens |
|---|---|
| Question matches ingested content semantically | Vector search scores high, chunks retrieved |
| Question uses exact terms / product codes / names | BM25 boosts those chunks up the fused ranking |
| Both vector and keyword signals present | RRF combines both; best chunks surface regardless of which path found them |
| Nothing scores above 0.6 (vector) | LLM skipped entirely, noContent response returned |
| Content not ingested at all | Same as above |

---

## 6. What the Bot Can and Cannot Answer

```mermaid
flowchart LR
    subgraph CAN["✅ Bot CAN Answer"]
        C1([Questions about\nyour uploaded PDFs])
        C2([Questions about\nfetched URL pages])
        C3([Questions about\npasted text articles])
        C4([4 built-in sample articles\nPassword · Billing\nCancellation · Support hours])
        C5([Follow-up questions\nusing session memory])
    end

    subgraph CANNOT["❌ Bot CANNOT Answer"]
        N1([Content not in any ingested document\n→ Handoff triggered])
        N2([General knowledge\nno AI training data used])
        N3([Scanned image PDFs\nno text to extract])
        N4([JS-rendered pages behind login\nserver fetch gets empty HTML])
        N5([Blocked topics\nlottery · casino · gambling])
    end

    style CAN    fill:#dcfce7,stroke:#16a34a
    style CANNOT fill:#fee2e2,stroke:#dc2626
```

---

## 7. Component Class Diagram

```mermaid
classDiagram
    direction TB

    class ChatController {
        +chat(ChatRequest) ResponseEntity~ChatResponse~
        +health() ResponseEntity~String~
    }

    class DocumentController {
        -Tika tika
        -HttpClient httpClient
        +ingest(Map) ResponseEntity~Map~
        +upload(MultipartFile, title, url) ResponseEntity~Map~
        +ingestUrl(Map) ResponseEntity~Map~
        +clear() ResponseEntity~Map~
    }

    class ChatService {
        -SupportAssistant assistant
        -InputGuardrail inputGuardrail
        -OutputGuardrail outputGuardrail
        -RetrievalService retrievalService
        +chat(ChatRequest) ChatResponse
    }

    class RetrievalService {
        -DocumentIngestionService ingestionService
        -EmbeddingModel embeddingModel
        -BM25Index bm25Index
        -ChatbotProperties props
        +hybridSearch(question) List~RetrievedChunk~
        +hybridSearchAsSegments(question) List~TextSegment~
        +bestScore(question) double
        +hasRelevantContent(question) boolean
    }

    class RetrievedChunk {
        <<value object>>
        +String text
        +Metadata metadata
        +double rrfScore
        +double vectorScore
    }

    class BM25Index {
        -List~DocEntry~ docs
        -Map~String·Integer~ docFreq
        -long totalTokens
        +index(docId, text, metadata) void
        +search(query, topK) List~SearchResult~
        +clear() void
        +size() int
    }

    class DocumentIngestionService {
        -InMemoryEmbeddingStore embeddingStore
        -EmbeddingModel embeddingModel
        -BM25Index bm25Index
        -Path storePath
        +ingest(title, url, content) void
        +clearAll() void
        +getEmbeddingStore() EmbeddingStore
        +saveToDisk() void
    }

    class SupportAssistant {
        <<interface · @AiService>>
        +chat(sessionId, userMessage) String
    }

    class InputGuardrail {
        -List OFF_TOPIC_PATTERNS
        -List INJECTION_PATTERNS
        -Pattern CREDIT_CARD
        -Pattern SSN
        +check(userMessage) GuardrailResult
    }

    class OutputGuardrail {
        -Pattern CREDIT_CARD
        -Pattern SSN
        -List LOW_CONFIDENCE_PHRASES
        +check(llmAnswer) GuardrailResult
    }

    class GuardrailResult {
        <<value object>>
        +Status PASS|WARN|BLOCK|HANDOFF
        +String message
        +pass() GuardrailResult$
        +warn(msg) GuardrailResult$
        +block(msg) GuardrailResult$
        +handoff() GuardrailResult$
    }

    class ChatRequest {
        +String sessionId
        +String message
    }

    class ChatResponse {
        +String sessionId
        +String answer
        +boolean blocked
        +boolean handoffRequired
        +String reason
        +double confidence
        +of()$ ChatResponse
        +blocked()$ ChatResponse
        +handoff()$ ChatResponse
        +noContent()$ ChatResponse
    }

    class LangChain4jConfig {
        -ChatbotProperties props
        +embeddingStore() EmbeddingStore
        +contentRetriever(RetrievalService) ContentRetriever
        +newMemory() MessageWindowChatMemory
    }

    class ChatbotProperties {
        +int topK = 5
        +double minScore = 0.6
        +int maxMessages = 20
        +double bm25Weight = 0.5
    }

    class SampleDataLoader {
        +run(ApplicationArguments) void
    }

    ChatController --> ChatService
    ChatController ..> ChatRequest
    ChatController ..> ChatResponse
    DocumentController --> DocumentIngestionService
    ChatService --> InputGuardrail
    ChatService --> OutputGuardrail
    ChatService --> SupportAssistant
    ChatService --> RetrievalService
    RetrievalService --> BM25Index
    RetrievalService --> DocumentIngestionService
    RetrievalService ..> RetrievedChunk
    InputGuardrail ..> GuardrailResult
    OutputGuardrail ..> GuardrailResult
    DocumentIngestionService --> BM25Index
    SampleDataLoader --> DocumentIngestionService
    LangChain4jConfig --> ChatbotProperties
    LangChain4jConfig --> RetrievalService
```

---

## 8. Package Structure

```
src/
└── main/
    ├── java/com/chatbot/
    │   ├── SupportChatbotApplication.java       ← Spring Boot entry point
    │   │
    │   ├── config/
    │   │   ├── LangChain4jConfig.java            ← Wires EmbeddingStore, hybrid ContentRetriever, Memory
    │   │   └── ChatbotProperties.java            ← Binds chatbot.* from application.properties
    │   │
    │   ├── controller/
    │   │   ├── ChatController.java               ← POST /api/chat · GET /api/health
    │   │   └── DocumentController.java           ← POST /ingest · /upload · /ingest-url · DELETE /clear
    │   │
    │   ├── guardrails/
    │   │   ├── GuardrailResult.java              ← PASS / WARN / BLOCK / HANDOFF value object
    │   │   ├── InputGuardrail.java               ← Checks user message BEFORE LLM
    │   │   └── OutputGuardrail.java              ← Checks LLM answer BEFORE user sees it
    │   │
    │   ├── model/
    │   │   ├── ChatRequest.java                  ← { sessionId, message }
    │   │   └── ChatResponse.java                 ← { answer, blocked, handoffRequired, reason, confidence }
    │   │
    │   └── service/
    │       ├── BM25Index.java                    ← In-memory keyword index (TF·IDF·BM25 formula)
    │       ├── ChatService.java                  ← Orchestrates the full pipeline
    │       ├── DocumentIngestionService.java     ← Split → Embed → Vector store + BM25 → Persist to disk
    │       ├── RetrievalService.java             ← Hybrid search: vector + BM25 → RRF fusion → gate
    │       ├── SupportAssistant.java             ← @AiService — RAG + LLM + Memory
    │       └── SampleDataLoader.java             ← Loads 4 sample articles at startup
    │
    └── resources/
        ├── application.properties                ← Port, OpenAI keys, chatbot tuning, store path
        ├── static/
        │   └── index.html                        ← Aurum AI — Chat tab + Ingest tab (PDF/URL/Text)
        └── documents/                            ← Optional static article files

data/
└── embedding-store.json                          ← Persisted vector store (auto-created, gitignored)
```

---

## 9. Quick Start

### Prerequisites
- Java 17+
- Maven 3.8+
- OpenAI API key

### Run

```bash
export OPEN_AI_PASS_KEY=sk-...
mvn spring-boot:run
```

Open **http://localhost:8083**

### Try it in 3 steps

```
Step 1 — Click "Ingest Document" tab
         Drop a PDF onto the upload zone → click "Upload & Ingest PDF"
         Wait for the green ✅ toast

Step 2 — Click "Chat" tab
         Ask a question about the content of your PDF

Step 3 — See the answer with source citation
         [Source: Your Document Title]
```

---

## 10. API Reference

### POST `/api/chat`
```json
// Request
{ "sessionId": "user-123", "message": "What is the rent amount?" }

// Response — answer found in documents
{ "sessionId": "user-123", "answer": "The rent amount is $1,200 per month. [Source: Rent Receipt]", "blocked": false, "handoffRequired": false }

// Response — not found in documents
{ "sessionId": "user-123", "answer": "I'm not sure – let me connect you with a human agent...", "blocked": false, "handoffRequired": true }

// Response — blocked by guardrail
{ "sessionId": "user-123", "answer": "I'm sorry, I can't help with that.", "blocked": true, "handoffRequired": false, "reason": "Prompt injection detected." }
```

### POST `/api/documents/upload` — PDF file upload
```bash
curl -X POST http://localhost:8083/api/documents/upload \
  -F "file=@/path/to/document.pdf" \
  -F "title=Rent Receipt Jan 2024"

# Response
{ "status": "ingested", "title": "Rent Receipt Jan 2024", "characters": "3421" }
```

### POST `/api/documents/ingest-url` — fetch and ingest a public URL
```bash
curl -X POST http://localhost:8083/api/documents/ingest-url \
  -H "Content-Type: application/json" \
  -d '{ "url": "https://your-domain.com/article", "title": "My Article" }'

# Response
{ "status": "ingested", "title": "My Article", "url": "https://...", "characters": "12500" }
```

### POST `/api/documents/ingest` — plain text
```bash
curl -X POST http://localhost:8083/api/documents/ingest \
  -H "Content-Type: application/json" \
  -d '{ "title": "Shipping Policy", "url": "https://example.com/shipping", "content": "We ship to all 50 states..." }'
```

### DELETE `/api/documents/clear` — wipe all ingested documents
```bash
curl -X DELETE http://localhost:8083/api/documents/clear

# Response
{ "status": "cleared", "message": "All ingested documents removed." }
```

### GET `/api/health`
```bash
curl http://localhost:8083/api/health
# → "Support Chatbot is running"
```

---

## 11. Chat UI Guide

```
┌─────────────────────┬──────────────────────────────────────────────────────┐
│   SIDEBAR           │  [ Chat ]  [ Ingest Document 3 ]          [ + ]       │
│                     ├──────────────────────────────────────────────────────┤
│  🔮 Aurum AI     │                                                        │
│  sess-abc123  🔄    │   ╔══════════════════════════════════════════╗         │
│  ● Connected        │   ║   📄 Drop your PDF here or click browse  ║         │
│                     │   ║                                          ║         │
│  Response Types     │   ║   Supports PDF · DOC · DOCX · TXT        ║         │
│  🟣 Answer          │   ╚══════════════════════════════════════════╝         │
│  🔴 Blocked         │                                                        │
│  🟡 Handoff         │   ──────────── or fetch from a URL ─────────────       │
│                     │                                                        │
│  Quick Tests        │   🔗 [ https://your-domain.com/article    ]            │
│  🔑 Password reset  │   Title [ My Article                      ]            │
│  🌤 Off-topic test  │   [ 🌐 Fetch & Ingest URL ]                            │
│  🛡 Injection test  │                                                        │
│  ❌ Cancellation    │   ──────────── or paste text manually ───────────      │
│                     │                                                        │
│  Knowledge Base     │   Title / URL / Content fields                         │
│  ● System Design    │   [ Ingest Article ]                                   │
│  ● Rent Receipt     │                                                        │
│                     ├──────────────────────────────────────────────────────┤
│  [ Clear Chat ]     │  Knowledge Base — 2 articles     [ 🗑 Clear All ]      │
└─────────────────────┴──────────────────────────────────────────────────────┘
```

**Response badge meanings:**

| Badge | Colour | Meaning |
|---|---|---|
| `Answer` | 🟣 Purple | Answer found and returned from your documents |
| `Blocked` | 🔴 Red | Guardrail blocked the request or response |
| `Handoff` | 🟡 Yellow | No matching content — flagged for human agent |

---

## 12. Configuration Reference

| Property | Env Variable | Default | What it controls |
|---|---|---|---|
| `server.port` | — | `8083` | HTTP port |
| `langchain4j.open-ai.chat-model.api-key` | `OPEN_AI_PASS_KEY` | _(required)_ | OpenAI API key |
| `langchain4j.open-ai.chat-model.model-name` | `OPEN_AI_MODEL` | `gpt-4o-mini` | Which chat model to use |
| `langchain4j.open-ai.chat-model.temperature` | — | `0.2` | Lower = more factual, less creative |
| `langchain4j.open-ai.chat-model.max-tokens` | — | `2048` | Max tokens per response |
| `langchain4j.open-ai.embedding-model.model-name` | `OPEN_AI_EMBEDDING_MODEL` | `text-embedding-3-small` | Embedding model for RAG |
| `chatbot.top-k` | `CHATBOT_TOP_K` | `5` | How many chunks to retrieve per question |
| `chatbot.min-score` | `CHATBOT_MIN_SCORE` | `0.6` | Minimum vector similarity to pass the LLM gate |
| `chatbot.bm25-weight` | — | `0.5` | BM25 share in RRF fusion (0 = pure vector · 1 = pure BM25) |
| `chatbot.max-messages` | `CHATBOT_MAX_MESSAGES` | `20` | Conversation memory window per session |
| `chatbot.store-path` | `CHATBOT_STORE_PATH` | `./data/embedding-store.json` | Disk path for persisted vector store |

---

## 13. Swapping the Vector Store

The default is in-memory (resets on restart). For production, swap in `LangChain4jConfig.java`:

```java
// Chroma
@Bean
public EmbeddingStore<TextSegment> embeddingStore() {
    return ChromaEmbeddingStore.builder()
            .baseUrl("http://localhost:8000")
            .collectionName("documents").build();
}

// Qdrant
@Bean
public EmbeddingStore<TextSegment> embeddingStore() {
    return QdrantEmbeddingStore.builder()
            .host("localhost").port(6334)
            .collectionName("documents").build();
}

// pgvector (PostgreSQL)
@Bean
public EmbeddingStore<TextSegment> embeddingStore(DataSource ds) {
    return PgVectorEmbeddingStore.builder()
            .datasource(ds).table("embeddings").dimension(1536).build();
}
```

---

## 14. Extending the System

| What to add | Where to change |
|---|---|
| New blocked keywords | `InputGuardrail.OFF_TOPIC_PATTERNS` |
| New injection patterns | `InputGuardrail.INJECTION_PATTERNS` |
| Trigger handoff on more phrases | `OutputGuardrail.LOW_CONFIDENCE_PHRASES` |
| Real human handoff (Zendesk / Slack) | `ChatService` — after `outputResult.isHandoff()` |
| Swap to persistent vector DB | Replace `InMemoryEmbeddingStore` in `LangChain4jConfig` with Chroma / Qdrant / pgvector |
| OCR for scanned PDFs | Add Tesseract before Tika in `DocumentController.upload()` |
| JS-rendered pages (Playwright/Selenium) | Replace `HttpClient` fetch in `DocumentController.ingestUrl()` |
| Auth / API key protection | Add Spring Security filter before `ChatController` |
| Persistent session memory | Replace `MessageWindowChatMemory` with Redis-backed memory |
