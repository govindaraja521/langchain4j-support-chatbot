# NexaChat AI — Support Chatbot with Guardrails

> **LangChain4j 0.36 · Spring Boot 3.3 · OpenAI GPT-4o-mini · RAG Pipeline**

A production-ready skeleton for a support chatbot that answers only from your help-center articles, blocks unsafe or off-topic requests, detects low-confidence answers, and flags conversations for human handoff — all with a built-in premium chat UI.

---

## What Is This?

This repo is a **production skeleton for a customer support chatbot** — something you'd build before wiring it into a real product like Zendesk, Intercom, or your own support portal.

**The core idea in one sentence:** A user asks a support question → the bot answers *only* from your help-center articles → unsafe or off-topic questions are blocked before they ever reach the AI → low-confidence answers are flagged for a human agent instead of guessing.

### Three things it demonstrates

**1. RAG (Retrieval-Augmented Generation)**
Instead of letting the LLM answer from general knowledge (which leads to hallucinations), it first searches your article database for relevant content, then passes only those chunks to the LLM. The answer is always grounded in something you wrote.

**2. Guardrails on both sides of the LLM**
- *Before* the LLM — blocks prompt injections, jailbreaks, and off-topic questions (weather, crypto, sports)
- *After* the LLM — catches PII leaking out, detects when the LLM is uncertain, and flags competitor mentions

**3. Human handoff**
When the LLM isn't confident (uses phrases like "I'm not sure" or "probably"), it doesn't guess — it returns a `handoffRequired: true` flag so your system can route the user to a real agent.

### What it is NOT
- Not a finished product — there's no real ticket system, no auth, no persistent database (the vector store is in-memory and resets on restart)
- Not a general-purpose chatbot — it's intentionally constrained to answer only from the articles you feed it

### Who it's for
A developer who wants to understand how to build a safe, grounded support bot with LangChain4j and Spring Boot — and use it as a starting point to plug in a real vector DB, a real handoff integration (Zendesk/Slack), and a real article source.

---

## Table of Contents

1. [Purpose](#purpose)
2. [Architecture Overview](#architecture-overview)
3. [Request Flow — Sequence Diagram](#request-flow--sequence-diagram)
4. [RAG Ingestion Pipeline](#rag-ingestion-pipeline)
5. [Guardrail Decision Tree](#guardrail-decision-tree)
6. [Component Class Diagram](#component-class-diagram)
7. [Package Structure](#package-structure)
8. [Configuration Reference](#configuration-reference)
9. [Quick Start](#quick-start)
10. [API Reference](#api-reference)
11. [Chat UI](#chat-ui)
12. [Swapping the Vector Store](#swapping-the-vector-store)
13. [Extending the System](#extending-the-system)

---

## Purpose

| Goal | How it's achieved |
|---|---|
| Answer only from verified help articles | RAG: every answer is grounded in retrieved chunks from the vector store |
| Block off-topic questions | `InputGuardrail` checks keywords before the LLM is called |
| Block prompt injection & jailbreaks | `InputGuardrail` regex patterns on the raw user message |
| Prevent PII leakage in responses | `OutputGuardrail` regex on the LLM's answer before it reaches the user |
| Flag low-confidence answers | `OutputGuardrail` detects hedge phrases ("I'm not sure", "probably") |
| Human escalation | `handoffRequired: true` returned when confidence is low |
| Per-session memory | `@MemoryId` on `SupportAssistant` — each session gets its own sliding window |
| Zero-infra local dev | `InMemoryEmbeddingStore` — no external vector DB needed to run locally |

---

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────┐
│                        CLIENT LAYER                                  │
│                                                                      │
│   Browser (NexaChat UI)          External API Consumer               │
│   localhost:8083/                curl / Postman / frontend           │
└──────────────────────┬──────────────────────────────────────────────┘
                       │  HTTP / JSON
┌──────────────────────▼──────────────────────────────────────────────┐
│                     CONTROLLER LAYER                                  │
│                                                                      │
│   ChatController                   DocumentController                │
│   POST /api/chat                   POST /api/documents/ingest        │
│   GET  /api/health                                                   │
└──────────┬───────────────────────────────────┬──────────────────────┘
           │                                   │
┌──────────▼──────────────────┐   ┌────────────▼─────────────────────┐
│       SERVICE LAYER          │   │       INGESTION PIPELINE          │
│                              │   │                                   │
│  ChatService                 │   │  DocumentIngestionService         │
│  ┌─────────────────────┐     │   │  ┌─────────────────────────────┐ │
│  │ 1. InputGuardrail   │     │   │  │ 1. Document.from(text)      │ │
│  │ 2. SupportAssistant │     │   │  │ 2. DocumentSplitter         │ │
│  │    (RAG + LLM)      │     │   │  │    (500 tokens, 50 overlap) │ │
│  │ 3. OutputGuardrail  │     │   │  │ 3. EmbeddingModel.embedAll  │ │
│  └─────────────────────┘     │   │  │ 4. EmbeddingStore.addAll    │ │
│                              │   │  └─────────────────────────────┘ │
│  SampleDataLoader            │   │                                   │
│  (loads 4 articles at boot)  │   │  Runs at startup + on API call    │
└──────────┬───────────────────┘   └────────────┬─────────────────────┘
           │                                    │
┌──────────▼────────────────────────────────────▼─────────────────────┐
│                      LANGCHAIN4J LAYER                                │
│                                                                      │
│  SupportAssistant (@AiService)                                       │
│  ┌────────────────────────────────────────────────────────────────┐ │
│  │  @SystemMessage  → constrains LLM to help-center articles only │ │
│  │  @MemoryId       → per-session MessageWindowChatMemory (20 msg)│ │
│  │  ContentRetriever→ top-5 chunks, min similarity 0.6            │ │
│  └────────────────────────────────────────────────────────────────┘ │
│                                                                      │
│  LangChain4jConfig                                                   │
│  ├── EmbeddingStore<TextSegment>  (InMemoryEmbeddingStore)           │
│  ├── ContentRetriever             (EmbeddingStoreContentRetriever)   │
│  └── MessageWindowChatMemory      (per session, maxMessages=20)      │
└──────────────────────────────┬───────────────────────────────────────┘
                               │  HTTPS
┌──────────────────────────────▼───────────────────────────────────────┐
│                        OPENAI API                                     │
│                                                                      │
│  Chat Model:      gpt-4o-mini   (temperature=0.2, max_tokens=2048)  │
│  Embedding Model: text-embedding-3-small                             │
└──────────────────────────────────────────────────────────────────────┘
```

---

## Request Flow — Sequence Diagram

```mermaid
sequenceDiagram
    actor User
    participant UI as NexaChat UI<br/>(Browser)
    participant CC as ChatController
    participant CS as ChatService
    participant IG as InputGuardrail
    participant SA as SupportAssistant<br/>(@AiService)
    participant CR as ContentRetriever
    participant VS as EmbeddingStore<br/>(Vector Store)
    participant LLM as OpenAI LLM<br/>(gpt-4o-mini)
    participant OG as OutputGuardrail

    User->>UI: Types a message
    UI->>CC: POST /api/chat<br/>{ sessionId, message }

    CC->>CS: chat(request)

    CS->>IG: check(userMessage)

    alt Injection detected
        IG-->>CS: BLOCK "Prompt injection detected"
        CS-->>CC: ChatResponse { blocked: true }
        CC-->>UI: 400 blocked response
        UI-->>User: 🔴 Blocked badge
    else Off-topic keyword
        IG-->>CS: BLOCK "Support questions only"
        CS-->>CC: ChatResponse { blocked: true }
        CC-->>UI: blocked response
        UI-->>User: 🔴 Blocked badge
    else PII in input
        IG-->>CS: WARN (passes through)
        CS->>SA: chat(sessionId, message)
    else Clean input
        IG-->>CS: PASS
        CS->>SA: chat(sessionId, message)
    end

    SA->>CR: retrieve(userMessage)
    CR->>VS: similaritySearch(embedding, topK=5, minScore=0.6)
    VS-->>CR: top-k TextSegments
    CR-->>SA: relevant chunks

    SA->>LLM: [SystemMessage] + [Memory] + [Chunks] + [UserMessage]
    LLM-->>SA: answer text

    SA-->>CS: llmAnswer

    CS->>OG: check(llmAnswer)

    alt PII in output (credit card / SSN)
        OG-->>CS: BLOCK "Sensitive data blocked"
        CS-->>CC: ChatResponse { blocked: true }
        UI-->>User: 🔴 Blocked badge
    else Low-confidence phrase detected
        OG-->>CS: HANDOFF
        CS-->>CC: ChatResponse { handoffRequired: true, answer: llmAnswer + footer }
        UI-->>User: 🟡 Handoff badge
    else Clean output
        OG-->>CS: PASS
        CS-->>CC: ChatResponse { answer: llmAnswer }
        UI-->>User: 🟣 Answer bubble
    end
```

---

## RAG Ingestion Pipeline

```mermaid
flowchart LR
    A([Article text\ntitle + url + content]) --> B[Document.from\nwith Metadata]
    B --> C[DocumentSplitter\nrecursive\n500 tokens · 50 overlap]
    C --> D[TextSegment list]
    D --> E[EmbeddingModel\ntext-embedding-3-small]
    E --> F[Embedding vectors]
    F --> G[(InMemoryEmbeddingStore\nor Chroma / Qdrant / pgvector)]

    style A fill:#ede9ff,stroke:#6c63ff
    style G fill:#e0f2fe,stroke:#0369a1
```

**At query time**, the same `EmbeddingModel` converts the user's question into a vector, and `EmbeddingStoreContentRetriever` does a cosine similarity search to return the top-5 most relevant chunks (min score 0.6).

**4 sample articles** are loaded at startup by `SampleDataLoader`:

| Article | URL |
|---|---|
| How to Reset Your Password | help.example.com/reset-password |
| How to Cancel Your Subscription | help.example.com/cancel-subscription |
| How to Update Your Billing Details | help.example.com/billing-update |
| Contacting Customer Support | help.example.com/contact-support |

---

## Guardrail Decision Tree

```mermaid
flowchart TD
    A([User Message]) --> B{InputGuardrail}

    B -->|Injection pattern\nignore instructions\nact as / jailbreak| C[🔴 BLOCK\nPrompt injection detected]
    B -->|Off-topic keyword\nweather / crypto / sports| D[🔴 BLOCK\nSupport questions only]
    B -->|PII in input\ncredit card / SSN| E[⚠️ WARN — passes through\nlogged for review]
    B -->|Clean| F[SupportAssistant\nRAG + LLM]
    E --> F

    F --> G[LLM Answer]
    G --> H{OutputGuardrail}

    H -->|Credit card or SSN\nin LLM response| I[🔴 BLOCK\nSensitive data removed]
    H -->|Hedge phrases\ni'm not sure / probably\ni think / i believe| J[🟡 HANDOFF\nhandoffRequired: true]
    H -->|Clean response| K[🟢 PASS\nanswer returned]

    C --> Z([ChatResponse\nblocked: true])
    D --> Z
    I --> Z
    J --> Y([ChatResponse\nhandoffRequired: true])
    K --> X([ChatResponse\nanswer: text])

    style C fill:#fee2e2,stroke:#dc2626
    style D fill:#fee2e2,stroke:#dc2626
    style I fill:#fee2e2,stroke:#dc2626
    style J fill:#fef3c7,stroke:#d97706
    style K fill:#dcfce7,stroke:#16a34a
    style X fill:#ede9ff,stroke:#6c63ff
    style Y fill:#fef3c7,stroke:#d97706
    style Z fill:#fee2e2,stroke:#dc2626
```

---

## Component Class Diagram

```mermaid
classDiagram
    direction TB

    class ChatController {
        +chat(ChatRequest) ResponseEntity~ChatResponse~
        +health() ResponseEntity~String~
    }

    class DocumentController {
        +ingest(Map) ResponseEntity~Map~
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
        <<interface>>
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
        -List COMPETITOR_NAMES
        +check(llmAnswer) GuardrailResult
    }

    class GuardrailResult {
        <<value object>>
        +Status status
        +String message
        +pass() GuardrailResult
        +warn(msg) GuardrailResult
        +block(msg) GuardrailResult
        +handoff() GuardrailResult
        +isBlocked() boolean
        +isHandoff() boolean
        +isWarn() boolean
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
        +of(sessionId, answer) ChatResponse
        +blocked(sessionId, reason) ChatResponse
        +handoff(sessionId, answer) ChatResponse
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
    DocumentController --> DocumentIngestionService
    ChatService --> InputGuardrail
    ChatService --> OutputGuardrail
    ChatService --> SupportAssistant
    InputGuardrail ..> GuardrailResult
    OutputGuardrail ..> GuardrailResult
    SampleDataLoader --> DocumentIngestionService
    LangChain4jConfig --> ChatbotProperties
    ChatController ..> ChatRequest
    ChatController ..> ChatResponse
```

---

## Package Structure

```
src/
└── main/
    ├── java/com/chatbot/
    │   ├── SupportChatbotApplication.java     ← Spring Boot entry point
    │   │
    │   ├── config/
    │   │   ├── LangChain4jConfig.java          ← Wires EmbeddingStore, ContentRetriever, Memory
    │   │   └── ChatbotProperties.java          ← Binds chatbot.* from application.properties
    │   │
    │   ├── controller/
    │   │   ├── ChatController.java             ← POST /api/chat, GET /api/health
    │   │   └── DocumentController.java         ← POST /api/documents/ingest
    │   │
    │   ├── guardrails/
    │   │   ├── GuardrailResult.java            ← PASS / WARN / BLOCK / HANDOFF value object
    │   │   ├── InputGuardrail.java             ← Checks user message before LLM
    │   │   └── OutputGuardrail.java            ← Checks LLM answer before user sees it
    │   │
    │   ├── model/
    │   │   ├── ChatRequest.java                ← { sessionId, message }
    │   │   └── ChatResponse.java               ← { sessionId, answer, blocked, handoffRequired, reason }
    │   │
    │   └── service/
    │       ├── ChatService.java                ← Orchestrates the full pipeline
    │       ├── SupportAssistant.java           ← @AiService — RAG + LLM + Memory
    │       ├── DocumentIngestionService.java   ← Split → Embed → Store
    │       └── SampleDataLoader.java           ← Loads 4 articles at startup
    │
    └── resources/
        ├── application.properties              ← All config (port, OpenAI keys, chatbot tuning)
        ├── static/
        │   └── index.html                      ← NexaChat AI — built-in chat UI
        └── documents/                          ← (optional) static article files
```

---

## Configuration Reference

All settings live in `application.properties` and can be overridden by environment variables.

| Property | Env Variable | Default | Description |
|---|---|---|---|
| `server.port` | — | `8083` | HTTP port |
| `langchain4j.open-ai.chat-model.api-key` | `OPEN_AI_PASS_KEY` | _(required)_ | OpenAI API key |
| `langchain4j.open-ai.chat-model.model-name` | `OPEN_AI_MODEL` | `gpt-4o-mini` | Chat model |
| `langchain4j.open-ai.chat-model.temperature` | — | `0.2` | Lower = more factual |
| `langchain4j.open-ai.chat-model.max-tokens` | — | `2048` | Max tokens per response |
| `langchain4j.open-ai.embedding-model.model-name` | `OPEN_AI_EMBEDDING_MODEL` | `text-embedding-3-small` | Embedding model |
| `langchain4j.open-ai.chat-model.base-url` | `OPEN_AI_BASE_URL` | `https://api.openai.com/v1` | Override for proxies |
| `chatbot.top-k` | `CHATBOT_TOP_K` | `5` | Chunks retrieved per query |
| `chatbot.min-score` | `CHATBOT_MIN_SCORE` | `0.6` | Minimum similarity threshold |
| `chatbot.max-messages` | `CHATBOT_MAX_MESSAGES` | `20` | Sliding memory window per session |

---

## Quick Start

### Prerequisites

- Java 17+
- Maven 3.8+
- An OpenAI API key

### Run

```bash
# Set your OpenAI key
export OPEN_AI_PASS_KEY=sk-...

# Start the app (loads 4 sample articles automatically)
mvn spring-boot:run
```

App starts on **http://localhost:8083**

---

## API Reference

### POST `/api/chat`

Send a user message and get a guardrail-checked AI response.

**Request**
```json
{
  "sessionId": "user-123",
  "message": "How do I reset my password?"
}
```

**Response — normal answer**
```json
{
  "sessionId": "user-123",
  "answer": "To reset your password, go to the login page and click 'Forgot Password'... [Source: How to Reset Your Password – https://help.example.com/reset-password]",
  "blocked": false,
  "handoffRequired": false,
  "reason": null
}
```

**Response — blocked**
```json
{
  "sessionId": "user-123",
  "answer": "I'm sorry, I can't help with that.",
  "blocked": true,
  "handoffRequired": false,
  "reason": "I can only help with support-related questions."
}
```

**Response — handoff**
```json
{
  "sessionId": "user-123",
  "answer": "I'm not sure – let me connect you with a human agent.\n\n---\n*I've flagged this conversation for a human agent who will follow up shortly.*",
  "blocked": false,
  "handoffRequired": true,
  "reason": null
}
```

---

### POST `/api/documents/ingest`

Add a new help article to the vector store at runtime.

**Request**
```json
{
  "title":   "Shipping Policy",
  "url":     "https://help.example.com/shipping",
  "content": "We ship to all 50 US states. Standard delivery takes 5–7 business days..."
}
```

**Response**
```json
{
  "status": "ingested",
  "title": "Shipping Policy"
}
```

---

### GET `/api/health`

```bash
curl http://localhost:8083/api/health
# → "Support Chatbot is running"
```

---

## Chat UI

Open **http://localhost:8083** in a browser — the built-in NexaChat AI interface loads automatically.

```
┌──────────────────┬──────────────────────────────────────────────┐
│   SIDEBAR        │            CHAT PANEL                         │
│                  │                                               │
│  🔮 NexaChat AI  │  ┌─────────────────────────────────────────┐ │
│  Session ID      │  │  How can I help you today?               │ │
│  Status: ● Live  │  │                                          │ │
│                  │  │  [Reset my password] [Cancel sub]        │ │
│  Response Types  │  │  [Update billing]   [Support hours]      │ │
│  🟣 Answer       │  └─────────────────────────────────────────┘ │
│  🔴 Blocked      │                                               │
│  🟡 Handoff      │  User: How do I reset my password?            │
│                  │  NexaChat: To reset your password... 🟣       │
│  Quick Tests     │                                               │
│  🔑 Password     │  User: What is the weather today?             │
│  🌤 Off-topic    │  NexaChat: I can only help with... 🔴         │
│  🛡 Injection    │                                               │
│  ❌ Cancellation │  ┌─────────────────────────────────────────┐ │
│                  │  │  Type your message…             [Send ▶] │ │
│  [Clear chat]    │  └─────────────────────────────────────────┘ │
└──────────────────┴──────────────────────────────────────────────┘
```

**Visual response states:**

| Badge | Colour | Meaning |
|---|---|---|
| `Answer` | Purple | Normal AI response from retrieved articles |
| `Blocked` | Red | Guardrail stopped the request or response |
| `Handoff` | Yellow | Low confidence — flagged for human agent |

---

## Swapping the Vector Store

Replace the `embeddingStore()` bean in `LangChain4jConfig.java`:

```java
// Chroma
@Bean
public EmbeddingStore<TextSegment> embeddingStore() {
    return ChromaEmbeddingStore.builder()
            .baseUrl("http://localhost:8000")
            .collectionName("support-articles")
            .build();
}

// Qdrant
@Bean
public EmbeddingStore<TextSegment> embeddingStore() {
    return QdrantEmbeddingStore.builder()
            .host("localhost")
            .port(6334)
            .collectionName("support-articles")
            .build();
}

// pgvector (PostgreSQL)
@Bean
public EmbeddingStore<TextSegment> embeddingStore(DataSource dataSource) {
    return PgVectorEmbeddingStore.builder()
            .datasource(dataSource)
            .table("support_embeddings")
            .dimension(1536)
            .build();
}
```

---

## Extending the System

| What to add | Where to change |
|---|---|
| New off-topic keywords | `InputGuardrail.OFF_TOPIC_PATTERNS` |
| New injection patterns | `InputGuardrail.INJECTION_PATTERNS` |
| Competitor names to flag | `OutputGuardrail.COMPETITOR_NAMES` |
| More low-confidence phrases | `OutputGuardrail.LOW_CONFIDENCE_PHRASES` |
| Real human handoff (Zendesk, Slack) | `ChatService` — after `outputResult.isHandoff()` |
| Persistent memory (Redis, DB) | Replace `MessageWindowChatMemory` in `LangChain4jConfig` |
| File upload ingestion | Add endpoint to `DocumentController` using Apache Tika |
| Auth / API keys | Add Spring Security filter before `ChatController` |
