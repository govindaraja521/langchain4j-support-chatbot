# NexaChat AI — Support Chatbot with Guardrails

> **LangChain4j 0.36 · Spring Boot 3.3 · OpenAI GPT-4o-mini · RAG Pipeline**

---

## What Is This?

A **production skeleton for a document-grounded support chatbot**. You feed it documents (PDFs, text articles) — it answers questions strictly from those documents. It never uses general AI knowledge, never guesses, and never answers from sources you haven't provided.

```
You upload a PDF  →  Text extracted  →  Stored in vector DB
                                               ↓
User asks a question  →  Relevant chunks retrieved  →  LLM answers from those chunks only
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

    subgraph UI["🖥️ NexaChat AI — Browser UI"]
        T1([Chat Tab])
        T2([Ingest Document Tab])
    end

    subgraph API["⚙️ Spring Boot API — Port 8083"]
        C1[ChatController\nPOST /api/chat]
        C2[DocumentController\nPOST /api/documents/ingest\nPOST /api/documents/upload]
    end

    subgraph PIPELINE["🔄 Processing Pipeline"]
        P1[ChatService\nOrchestrator]
        P2[DocumentIngestionService\nText → Chunks → Embeddings]
    end

    subgraph GUARDRAILS["🛡️ Guardrails"]
        G1[InputGuardrail\nCheck before LLM]
        G2[OutputGuardrail\nCheck after LLM]
    end

    subgraph RAG["🧠 RAG Engine — LangChain4j"]
        R1[SupportAssistant\n@AiService]
        R2[ContentRetriever\ntop-5 chunks · score ≥ 0.6]
        R3[(Vector Store\nInMemoryEmbeddingStore)]
    end

    subgraph OPENAI["☁️ OpenAI API"]
        O1[gpt-4o-mini\nChat Model]
        O2[text-embedding-3-small\nEmbedding Model]
    end

    U1 --> UI
    T1 -->|POST /api/chat| C1
    T2 -->|POST /api/documents/upload\nor /ingest| C2

    C1 --> P1
    C2 --> P2

    P1 --> G1
    G1 -->|PASS| R1
    G1 -->|BLOCK| C1

    R1 --> R2
    R2 --> R3
    R3 -->|top-k chunks| R1
    R1 --> O1
    O1 -->|answer| R1
    R1 --> G2
    G2 -->|PASS| C1
    G2 -->|BLOCK / HANDOFF| C1

    P2 --> O2
    O2 -->|vectors| R3

    style USER fill:#ede9ff,stroke:#6c63ff
    style UI fill:#f0f9ff,stroke:#0369a1
    style GUARDRAILS fill:#fef3c7,stroke:#d97706
    style RAG fill:#dcfce7,stroke:#16a34a
    style OPENAI fill:#f1f5f9,stroke:#64748b
```

---

## 2. Document Ingestion Flow

This is how your PDF or text gets turned into searchable knowledge.

```mermaid
flowchart LR
    subgraph INPUT["📥 Two Ways to Ingest"]
        A1([📄 Upload PDF / DOC / TXT\nDrag & drop in UI])
        A2([📝 Paste Text\nManual form in UI])
    end

    subgraph EXTRACT["🔍 Text Extraction"]
        B1[Apache Tika\nExtracts raw text\nfrom any file format]
        B2[Raw text\nfrom paste]
    end

    subgraph SPLIT["✂️ Chunking"]
        C[DocumentSplitter\nRecursive split\n500 tokens per chunk\n50 token overlap]
    end

    subgraph EMBED["🔢 Embedding"]
        D[OpenAI\ntext-embedding-3-small\nConverts each chunk\nto a vector]
    end

    subgraph STORE["💾 Storage"]
        E[(InMemoryEmbeddingStore\nStores vector + text\nfor each chunk)]
    end

    A1 --> B1
    A2 --> B2
    B1 --> C
    B2 --> C
    C --> D
    D --> E

    style INPUT fill:#ede9ff,stroke:#6c63ff
    style EXTRACT fill:#fef3c7,stroke:#d97706
    style SPLIT fill:#f0f9ff,stroke:#0369a1
    style EMBED fill:#dcfce7,stroke:#16a34a
    style STORE fill:#e0f2fe,stroke:#0369a1
```

**What happens to a PDF step by step:**

| Step | What happens | Technology |
|---|---|---|
| Upload | Browser sends file as multipart/form-data | `POST /api/documents/upload` |
| Extract | All text pulled out of the PDF | Apache Tika |
| Split | Text cut into ~500-token overlapping chunks | LangChain4j `DocumentSplitters` |
| Embed | Each chunk converted to a 1536-dim vector | OpenAI `text-embedding-3-small` |
| Store | Vector + text chunk saved together | `InMemoryEmbeddingStore` |

> ⚠️ **Scanned PDFs** (photos saved as PDF) contain no selectable text — Tika cannot extract from them. Only digital/text-based PDFs work.

---

## 3. Chat Request Flow

This is exactly what happens from the moment you type a message to when you see the answer.

```mermaid
sequenceDiagram
    actor User
    participant UI as 🖥️ NexaChat UI
    participant CC as ChatController
    participant CS as ChatService
    participant IG as 🛡️ InputGuardrail
    participant SA as 🧠 SupportAssistant
    participant VS as 💾 Vector Store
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

    Note over SA,VS: ── STEP 2: Search your documents ──
    CS->>SA: chat(sessionId, message)
    SA->>VS: similarity search\n(top-5 chunks, score ≥ 0.6)
    VS-->>SA: matching text chunks from your PDFs

    Note over SA,LLM: ── STEP 3: Generate answer ──
    SA->>LLM: SystemPrompt + Session Memory\n+ Retrieved Chunks + Question
    LLM-->>SA: answer (grounded in chunks only)
    SA-->>CS: llmAnswer

    Note over CS,OG: ── STEP 4: Check the output ──
    CS->>OG: check(llmAnswer)

    alt 🔴 PII in answer (credit card / SSN)
        OG-->>CS: BLOCK
        CS-->>UI: blocked:true · "Sensitive data removed"
        UI-->>User: 🔴 Red blocked badge
    else 🟡 No relevant content found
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

    subgraph SEARCH["🔍 Step 2 — Search Vector Store"]
        SS[EmbeddingStoreContentRetriever\nCosine similarity search\ntop-5 chunks · min score 0.6]
        QE --> SS
    end

    subgraph STORE["💾 Your Ingested Documents"]
        D1[Chunk A · score 0.92 ✅\nHighly relevant]
        D2[Chunk B · score 0.87 ✅\nHighly relevant]
        D3[Chunk C · score 0.71 ✅\nRelevant]
        D4[Chunk D · score 0.21 ❌\nBelow threshold — excluded]
    end

    SS --> D1
    SS --> D2
    SS --> D3
    SS --> D4

    subgraph PROMPT["🧠 Step 3 — Build LLM Prompt"]
        PR[System instruction + Session memory\n+ Retrieved chunks A, B, C\n+ User question\nSent to OpenAI gpt-4o-mini]
    end

    D1 --> PROMPT
    D2 --> PROMPT
    D3 --> PROMPT

    subgraph RESULT["✅ Step 4 — Grounded Answer"]
        AN([Answer with source citation\nOnly from chunks A, B, C])
    end

    PROMPT --> AN

    subgraph NOMATCH["🟡 When Nothing Matches"]
        NM[No chunks score above 0.6]
        NM --> HO[LLM returns handoff message\nhandoffRequired: true]
    end

    style QUERY   fill:#ede9ff,stroke:#6c63ff
    style SEARCH  fill:#f0f9ff,stroke:#0369a1
    style STORE   fill:#e0f2fe,stroke:#0369a1
    style PROMPT  fill:#f8fafc,stroke:#94a3b8
    style RESULT  fill:#dcfce7,stroke:#16a34a
    style NOMATCH fill:#fef3c7,stroke:#d97706
    style D4      fill:#fee2e2,stroke:#dc2626
    style HO      fill:#fef3c7,stroke:#d97706
```

**The key rule — the LLM only sees the retrieved chunks, not your whole document library or its own training data.**

| Situation | What happens |
|---|---|
| Question matches ingested content | Chunks retrieved, answer grounded in them |
| Question partially matches | Partial chunks retrieved, answer notes what is missing |
| Nothing scores above 0.6 | No chunks passed to LLM, handoff triggered |
| Content not ingested at all | Same as above — handoff |

---

## 6. What the Bot Can and Cannot Answer

```mermaid
flowchart LR
    subgraph CAN["✅ Bot CAN Answer"]
        C1([Questions about\nyour uploaded PDFs])
        C2([Questions about\npasted text articles])
        C3([4 built-in sample articles\nPassword · Billing\nCancellation · Support hours])
        C4([Follow-up questions\nusing session memory])
    end

    subgraph CANNOT["❌ Bot CANNOT Answer"]
        N1([Questions where content\nis not in any document\n→ Handoff])
        N2([General knowledge questions\nit uses no AI training data])
        N3([Scanned image PDFs\nno text to extract])
        N4([Live URLs / web pages\nnot fetched automatically])
        N5([Blocked topics\nlottery · casino · gambling])
    end

    style CAN fill:#dcfce7,stroke:#16a34a
    style CANNOT fill:#fee2e2,stroke:#dc2626
```

**The golden rule:** The bot's knowledge = exactly what you've ingested. Nothing more, nothing less.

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
        +ingest(Map) ResponseEntity~Map~
        +upload(MultipartFile, title, url) ResponseEntity~Map~
    }

    class ChatService {
        -SupportAssistant assistant
        -InputGuardrail inputGuardrail
        -OutputGuardrail outputGuardrail
        +chat(ChatRequest) ChatResponse
    }

    class DocumentIngestionService {
        -EmbeddingStore embeddingStore
        -EmbeddingModel embeddingModel
        +ingest(title, url, content) void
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
        +of()$ ChatResponse
        +blocked()$ ChatResponse
        +handoff()$ ChatResponse
    }

    class LangChain4jConfig {
        -ChatbotProperties props
        +embeddingStore() EmbeddingStore
        +contentRetriever() ContentRetriever
        +newMemory() MessageWindowChatMemory
    }

    class ChatbotProperties {
        +int topK = 5
        +double minScore = 0.6
        +int maxMessages = 20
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
    InputGuardrail ..> GuardrailResult
    OutputGuardrail ..> GuardrailResult
    SampleDataLoader --> DocumentIngestionService
    LangChain4jConfig --> ChatbotProperties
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
    │   │   ├── LangChain4jConfig.java            ← Wires EmbeddingStore, ContentRetriever, Memory
    │   │   └── ChatbotProperties.java            ← Binds chatbot.* from application.properties
    │   │
    │   ├── controller/
    │   │   ├── ChatController.java               ← POST /api/chat · GET /api/health
    │   │   └── DocumentController.java           ← POST /api/documents/ingest · /upload
    │   │
    │   ├── guardrails/
    │   │   ├── GuardrailResult.java              ← PASS / WARN / BLOCK / HANDOFF value object
    │   │   ├── InputGuardrail.java               ← Checks user message BEFORE LLM
    │   │   └── OutputGuardrail.java              ← Checks LLM answer BEFORE user sees it
    │   │
    │   ├── model/
    │   │   ├── ChatRequest.java                  ← { sessionId, message }
    │   │   └── ChatResponse.java                 ← { answer, blocked, handoffRequired, reason }
    │   │
    │   └── service/
    │       ├── ChatService.java                  ← Orchestrates the full pipeline
    │       ├── SupportAssistant.java             ← @AiService — RAG + LLM + Memory
    │       ├── DocumentIngestionService.java     ← Split → Embed → Store
    │       └── SampleDataLoader.java             ← Loads 4 sample articles at startup
    │
    └── resources/
        ├── application.properties                ← Port, OpenAI keys, chatbot tuning
        ├── static/
        │   └── index.html                        ← NexaChat AI chat UI (Chat + Ingest tabs)
        └── documents/                            ← Optional static article files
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

### POST `/api/documents/ingest` — plain text
```bash
curl -X POST http://localhost:8083/api/documents/ingest \
  -H "Content-Type: application/json" \
  -d '{ "title": "Shipping Policy", "url": "https://example.com/shipping", "content": "We ship to all 50 states..." }'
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
│  🔮 NexaChat AI     │                                                        │
│  sess-abc123  🔄    │   ╔══════════════════════════════════════════╗         │
│  ● Connected        │   ║   📄 Drop your PDF here or click browse  ║         │
│                     │   ║                                          ║         │
│  Response Types     │   ║   Supports PDF · DOC · DOCX · TXT        ║         │
│  🟣 Answer          │   ╚══════════════════════════════════════════╝         │
│  🔴 Blocked         │                                                        │
│  🟡 Handoff         │   ──────────── or paste text manually ────────────     │
│                     │                                                        │
│  Quick Tests        │   Title  [________________________]                    │
│  🔑 Password reset  │   URL    [________________________]                    │
│  🌤 Off-topic test  │   Content[                        ]                    │
│  🛡 Injection test  │          [                        ]                    │
│  ❌ Cancellation    │                                                        │
│                     │   [ ⬆ Upload & Ingest PDF ]  [ Ingest Article ]        │
│  Knowledge Base     │                                                        │
│  ● Rent Receipt     ├──────────────────────────────────────────────────────┤
│  ● Lease Agreement  │  Knowledge Base — 2 articles                           │
│                     │  📄 Rent Receipt Jan 2024          09:32 AM            │
│  [ Clear Chat ]     │  📄 Lease Agreement 2024           09:35 AM            │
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
| `chatbot.min-score` | `CHATBOT_MIN_SCORE` | `0.6` | Minimum similarity to include a chunk |
| `chatbot.max-messages` | `CHATBOT_MAX_MESSAGES` | `20` | Conversation memory window per session |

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
| Persistent vector store | Swap `InMemoryEmbeddingStore` in `LangChain4jConfig` |
| OCR for scanned PDFs | Add Tesseract before Tika in `DocumentController.upload()` |
| URL scraping (fetch a web page) | Add HTTP client in `DocumentController`, pass text to `ingest()` |
| Auth / API key protection | Add Spring Security filter before `ChatController` |
| Persistent session memory | Replace `MessageWindowChatMemory` with Redis-backed memory |
