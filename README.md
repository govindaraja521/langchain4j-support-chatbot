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
   - [2a. Three ingestion sources](#2a-three-ingestion-sources)
   - [2b. File upload (PDF / DOC / TXT)](#2b-source-1--file-upload-pdf--doc--txt)
   - [2c. URL fetch](#2c-source-2--url-fetch)
   - [2d. Plain text paste](#2d-source-3--plain-text-paste)
   - [2e. What the two storage indexes hold](#2e-what-the-two-storage-indexes-hold)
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
    U1([👤 User\nOpens localhost:8083])

    subgraph UI["🖥️  Browser UI — Aurum AI"]
        T1([💬 Chat Tab])
        T2([📥 Ingest Document Tab])
    end

    subgraph API["⚙️  Spring Boot API — Port 8083"]
        C1[ChatController\nPOST /api/chat]
        C2[DocumentController\nPOST /upload · /ingest · /ingest-url\nDELETE /clear]
    end

    subgraph CHAT_PIPE["🔄  Chat Pipeline"]
        P1[ChatService\nOrchestrates every step]
        subgraph GUARDS["🛡️  Guardrails"]
            G1[InputGuardrail\nBlocks unsafe input BEFORE LLM]
            G2[OutputGuardrail\nBlocks unsafe output AFTER LLM]
        end
        subgraph HYBRID["🔍  Hybrid Retrieval"]
            RS[RetrievalService\nVector + BM25 — RRF fusion + gate]
            VS[(Vector Store\nInMemoryEmbeddingStore)]
            BM[(BM25Index\nKeyword index)]
        end
        subgraph RAG["🧠  RAG Engine — LangChain4j"]
            SA[SupportAssistant\n@AiService]
            CR[ContentRetriever\nHybrid top-k chunks]
        end
    end

    subgraph INGEST["📦  Ingestion Pipeline"]
        DIS[DocumentIngestionService\nSplit → Embed → Store]
        VS2[(Vector Store)]
        BM2[(BM25Index)]
    end

    subgraph OPENAI["☁️  OpenAI API"]
        O1[gpt-4o-mini\nChat Completion]
        O2[text-embedding-3-small\nEmbedding Model]
    end

    U1 ==>|opens browser| UI
    T1 ==>|"POST /api/chat {sessionId, message}"| C1
    T2 -->|POST /api/documents/...| C2

    C1 ==>|forwards request| P1
    P1 ==>|check message first| G1
    G1 ==>|✅ clean — proceed| RS
    G1 -.->|"🔴 BLOCK\ninjection / off-topic"| C1

    RS -->|embed question + cosine search| VS
    RS -->|tokenise question + BM25 search| BM
    VS -.->|ranked vector hits| RS
    BM -.->|ranked keyword hits| RS
    RS ==>|"✅ best score >= 0.6\nfused top-k chunks"| SA
    RS -.->|"🟡 score below 0.6\nskip LLM entirely"| C1

    SA --> CR
    CR -->|hybrid search| VS
    CR -->|hybrid search| BM
    VS -.->|top-k chunks| CR
    BM -.->|top-k chunks| CR
    CR -.->|fused context chunks| SA
    SA ==>|system prompt + memory + chunks + question| O1
    O1 -.->|generated answer| SA
    SA ==>|check answer| G2
    G2 ==>|✅ clean answer| C1
    G2 -.->|"🔴 BLOCK — PII detected\n🟡 HANDOFF — low confidence"| C1

    C2 -->|raw content| DIS
    DIS -->|embed each chunk| O2
    O2 -.->|1536-float vectors| VS2
    DIS -->|tokenise each chunk| BM2

    style U1       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style UI       fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style T1       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style T2       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style C1       fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style C2       fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style CHAT_PIPE fill:#f8fafc,stroke:#6c63ff
    style GUARDS   fill:#fef3c7,stroke:#d97706
    style G1       fill:#fef3c7,stroke:#d97706,color:#78350f
    style G2       fill:#fef3c7,stroke:#d97706,color:#78350f
    style HYBRID   fill:#e0f2fe,stroke:#0369a1
    style RS       fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style VS       fill:#dcfce7,stroke:#16a34a,color:#14532d
    style BM       fill:#dcfce7,stroke:#16a34a,color:#14532d
    style RAG      fill:#dcfce7,stroke:#16a34a
    style SA       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style CR       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style INGEST   fill:#fef3c7,stroke:#d97706
    style P1       fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style DIS      fill:#fef3c7,stroke:#d97706,color:#78350f
    style VS2      fill:#dcfce7,stroke:#16a34a,color:#14532d
    style BM2      fill:#dcfce7,stroke:#16a34a,color:#14532d
    style OPENAI   fill:#f1f5f9,stroke:#64748b
    style O1       fill:#f1f5f9,stroke:#64748b,color:#1e293b
    style O2       fill:#f1f5f9,stroke:#64748b,color:#1e293b
```

---

## 2. Document Ingestion Flow

This is how a document gets turned into searchable knowledge — split, embedded into vectors, and keyword-indexed — ready for the chatbot to retrieve from.

---

### 2a. Three ingestion sources

Every ingestion path leads to the same pipeline. Only the entry point differs.

```mermaid
flowchart TD
    subgraph SOURCES["📥  Three Ways to Add Knowledge"]
        S1([📄 Upload a File\nPDF · DOC · DOCX · TXT])
        S2([🔗 Paste a URL\nAny public web page])
        S3([📝 Paste Plain Text\nHelp article · policy · FAQ])
    end

    subgraph ENDPOINTS["⚙️  API Endpoint per Source"]
        H1["POST /api/documents/upload\nMultipart file — Apache Tika extracts text"]
        H2["POST /api/documents/ingest-url\nServer fetches page — Tika strips HTML"]
        H3["POST /api/documents/ingest\nPlain text in JSON request body"]
    end

    subgraph PIPELINE["🔄  Shared Pipeline — same for all three sources"]
        direction LR
        P1[/"✂️ Split into chunks\n500 tokens · 50 overlap"/]
        P2[/"🔢 Embed each chunk\nOpenAI text-embedding-3-small"/]
        P3[/"💾 Store in two indexes\nVector Store + BM25Index"/]
        P1 -->|"chunk objects\nwith metadata"| P2
        P2 -->|"1536-float vector\nper chunk"| P3
    end

    S1 -->|"PDF / DOC / TXT bytes"| H1
    S2 -->|"URL string"| H2
    S3 -->|"raw text body"| H3

    H1 ==>|"extracted plain text\n+ page count"| P1
    H2 ==>|"cleaned plain text\nfrom HTML"| P1
    H3 ==>|"plain text\nas provided"| P1

    style SOURCES   fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style S1        fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style S2        fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style S3        fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style ENDPOINTS fill:#fef3c7,stroke:#d97706
    style H1        fill:#fef3c7,stroke:#d97706,color:#78350f
    style H2        fill:#fef3c7,stroke:#d97706,color:#78350f
    style H3        fill:#fef3c7,stroke:#d97706,color:#78350f
    style PIPELINE  fill:#dcfce7,stroke:#16a34a
    style P1        fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style P2        fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style P3        fill:#dcfce7,stroke:#16a34a,color:#14532d
```

---

### 2b. Source 1 — File upload (PDF / DOC / TXT)

```mermaid
flowchart TD
    START([📄 User drags a file onto the UI\nand clicks Upload])

    subgraph STEP1["🔍  Step 1 · Extract Text — Apache Tika"]
        B1["Tika reads raw file bytes\nauto-detects format"]
        B2["Strips all formatting\nextracts plain text only"]
        B3["Reads page count\nfrom PDF metadata"]
        B1 -->|"decoded text stream"| B2
        B2 -->|"plain text"| B3
    end

    subgraph STEP2["✂️  Step 2 · Split into Chunks — DocumentSplitter"]
        C1["Recursive split at sentence boundaries"]
        C2["500 tokens per chunk\n50 token overlap between chunks"]
        C3["Each chunk tagged:\ntitle · url · page number · totalPages"]
        C1 -->|"raw chunks"| C2
        C2 -->|"sized chunks"| C3
    end

    subgraph STEP3["🔢  Step 3 · Embed — OpenAI API"]
        D1["One API call per chunk\ntext-embedding-3-small"]
        D2["Returns 1536 floats\nrepresenting semantic meaning"]
        D1 -->|"embedding response"| D2
    end

    subgraph STEP4["💾  Step 4 · Dual Storage"]
        E1[("🗄️ Vector Store\nInMemoryEmbeddingStore\nstores vector + text + metadata")]
        E2[("📋 BM25Index\nIn-memory keyword index\nstores word frequency map")]
        E3["📁 data/embedding-store.json\nSerialized to disk after every ingest\nLoaded back automatically on restart"]
        E1 -->|"serialise to JSON"| E3
    end

    START ==>|"file bytes + title"| STEP1
    STEP1 ==>|"plain text + pageCount"| STEP2
    STEP2 ==>|"tagged chunks"| STEP3
    STEP3 -->|"vector per chunk"| E1
    STEP2 -->|"chunk text"| E2

    style START fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706
    style B1    fill:#fef3c7,stroke:#d97706,color:#78350f
    style B2    fill:#fef3c7,stroke:#d97706,color:#78350f
    style B3    fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP2 fill:#f0f9ff,stroke:#0369a1
    style C1    fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style C2    fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style C3    fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP3 fill:#ede9ff,stroke:#6c63ff
    style D1    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style D2    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP4 fill:#dcfce7,stroke:#16a34a
    style E1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

> ⚠️ Scanned PDFs (photos saved as PDF) contain no selectable text — Tika cannot extract from them. Only digital text-based PDFs work.

---

### 2c. Source 2 — URL fetch

```mermaid
flowchart TD
    START([🔗 User pastes a URL and title\nthen clicks Fetch and Ingest])

    subgraph STEP1["🌐  Step 1 · Fetch Page — Java HttpClient"]
        B1["HttpClient sends GET request\nUser-Agent: AurumAI/1.0\n15-second timeout"]
        B2{"HTTP status\ncode?"}
        ERR(["❌ Return error to user\nHTTP 4xx / 5xx"])
        B1 -->|"HTTP response"| B2
        B2 -->|"🔴 4xx / 5xx"| ERR
    end

    subgraph STEP2["🔍  Step 2 · Extract Text — Apache Tika"]
        C1["Tika parses raw HTML\nstrips all tags and scripts"]
        C2["Collapses excess whitespace\nnormalises line breaks"]
        C3["Clean plain text\nready for chunking"]
        C1 -->|"stripped text"| C2
        C2 -->|"normalised text"| C3
    end

    subgraph STEP3["✂️  Step 3 · Split into Chunks"]
        D["DocumentSplitter\n500 tokens · 50 overlap\nEach chunk tagged with title + url"]
    end

    subgraph STEP4["🔢  Step 4 · Embed — OpenAI API"]
        E["text-embedding-3-small\nOne API call per chunk\nReturns 1536-float vector"]
    end

    subgraph STEP5["💾  Step 5 · Dual Storage"]
        F1[("🗄️ Vector Store\nvectors + text + metadata")]
        F2[("📋 BM25Index\nword frequency map")]
        F3["📁 data/embedding-store.json\nSaved to disk"]
        F1 -->|"serialise"| F3
    end

    START ==>|"URL string + title"| STEP1
    B2 ==>|"✅ 200 OK\nHTML body stream"| STEP2
    STEP2 ==>|"clean plain text"| STEP3
    STEP3 ==>|"tagged chunks"| STEP4
    STEP4 -->|"vector per chunk"| F1
    STEP3 -->|"chunk text"| F2

    style START fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706
    style B1    fill:#fef3c7,stroke:#d97706,color:#78350f
    style B2    fill:#fef3c7,stroke:#d97706,color:#78350f
    style ERR   fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style STEP2 fill:#fef3c7,stroke:#d97706
    style C1    fill:#fef3c7,stroke:#d97706,color:#78350f
    style C2    fill:#fef3c7,stroke:#d97706,color:#78350f
    style C3    fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP3 fill:#f0f9ff,stroke:#0369a1
    style D     fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP4 fill:#ede9ff,stroke:#6c63ff
    style E     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP5 fill:#dcfce7,stroke:#16a34a
    style F1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style F2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style F3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

> ⚠️ JavaScript-rendered pages (SPAs, login-walled pages) return limited content — the server fetches raw HTML only, not JS-rendered output.

---

### 2d. Source 3 — Plain text paste

```mermaid
flowchart TD
    START([📝 User fills in title + URL + content\nand clicks Ingest Article])

    subgraph STEP1["✅  Step 1 · Validate Input"]
        B1{"Content\nblank?"}
        ERR(["❌ Return 400 error\nContent must not be empty"])
        OK["Text accepted as-is\nNo extraction needed"]
        B1 -->|"🔴 Yes — empty body"| ERR
        B1 -->|"✅ No — has content"| OK
    end

    subgraph STEP2["✂️  Step 2 · Split into Chunks"]
        C["DocumentSplitter\n500 tokens · 50 overlap\nEach chunk tagged with title + url"]
    end

    subgraph STEP3["🔢  Step 3 · Embed — OpenAI API"]
        D["text-embedding-3-small\nOne API call per chunk\nReturns 1536-float vector"]
    end

    subgraph STEP4["💾  Step 4 · Dual Storage"]
        E1[("🗄️ Vector Store\nvectors + text + metadata")]
        E2[("📋 BM25Index\nword frequency map")]
        E3["📁 data/embedding-store.json\nSaved to disk"]
        E1 -->|"serialise"| E3
    end

    START ==>|"title + url + content"| STEP1
    OK ==>|"plain text"| STEP2
    STEP2 ==>|"tagged chunks"| STEP3
    STEP3 -->|"vector per chunk"| E1
    STEP2 -->|"chunk text"| E2

    style START fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706
    style B1    fill:#fef3c7,stroke:#d97706,color:#78350f
    style ERR   fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style OK    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style STEP2 fill:#f0f9ff,stroke:#0369a1
    style C     fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP3 fill:#ede9ff,stroke:#6c63ff
    style D     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP4 fill:#dcfce7,stroke:#16a34a
    style E1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

---

### 2e. What the two storage indexes hold

After every ingest — regardless of source — each chunk is written to both stores simultaneously.

```mermaid
flowchart LR
    CHUNK([/"🧩 One chunk of text\ne.g. 'To reset your password go to login...'"\])

    subgraph VECTOR["💾  Vector Store — semantic search"]
        V1["text-embedding-3-small\nconverts chunk text to numbers"]
        V2[("InMemoryEmbeddingStore\n[ 0.021, -0.14, 0.87, ... ]\n1536 floats + text + metadata")]
        V3["📁 data/embedding-store.json\nPersisted to disk after every ingest\nLoaded back on app restart"]
        V1 -->|"1536-float array"| V2
        V2 -->|"serialise to JSON"| V3
    end

    subgraph BM25["📋  BM25Index — keyword search"]
        B1["Tokenizer splits into words\n'reset'  'password'  'go'  'login'"]
        B2["Counts term frequency per chunk\nand document frequency across all chunks"]
        B3[("BM25Index — DocEntry\n{ reset:2, password:3, login:1 }\nIn-memory only — no disk persistence")]
        B1 -->|"word list"| B2
        B2 -->|"stored in DocEntry"| B3
    end

    CHUNK ==>|"embed and store vector"| VECTOR
    CHUNK ==>|"tokenise and index keywords"| BM25

    style CHUNK  fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style VECTOR fill:#dcfce7,stroke:#16a34a
    style V1     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style V2     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style V3     fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style BM25   fill:#f0f9ff,stroke:#0369a1
    style B1     fill:#fef3c7,stroke:#d97706,color:#78350f
    style B2     fill:#fef3c7,stroke:#d97706,color:#78350f
    style B3     fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
```

| | Vector Store | BM25 Index |
|---|---|---|
| **What it stores** | Chunk text + 1536-number vector + metadata | Chunk text + word frequency map |
| **Used for** | Semantic similarity search | Exact keyword search |
| **Good at finding** | Meaning and context | Exact words, names, codes, emails |
| **Persisted to disk?** | ✅ Yes — `data/embedding-store.json` | ❌ No — rebuilt in memory on restart |
| **Survives restart?** | ✅ Yes | ❌ No — documents must be re-ingested |

---

## 3. Chat Request Flow

This is exactly what happens from the moment you type a message to when you see the answer.

```mermaid
sequenceDiagram
    actor User as 👤 User
    participant UI  as 🖥️ Aurum AI UI
    participant CC  as ⚙️ ChatController
    participant CS  as 🔄 ChatService
    participant IG  as 🛡️ InputGuardrail
    participant RS  as 🔍 RetrievalService
    participant VS  as 💾 Vector Store
    participant BMI as 📋 BM25Index
    participant SA  as 🧠 SupportAssistant
    participant CR  as 🔄 ContentRetriever
    participant LLM as ☁️ OpenAI LLM
    participant OG  as 🛡️ OutputGuardrail

    User->>UI: Types a question and hits Send
    UI->>CC: POST /api/chat { sessionId, message }
    CC->>CS: chat(request)

    Note over CS,IG: ── STEP 1 · Input Guard ──────────────────────
    CS->>IG: check(userMessage)
    alt 🔴 Prompt injection detected
        IG-->>CS: BLOCK — "Prompt injection detected"
        CS-->>UI: { blocked: true, reason: "Prompt injection" }
        UI-->>User: 🔴 Blocked badge shown
    else 🔴 Off-topic keyword matched
        IG-->>CS: BLOCK — "Unrelated topic"
        CS-->>UI: { blocked: true, reason: "Off-topic" }
        UI-->>User: 🔴 Blocked badge shown
    else ⚠️ PII detected in question
        IG-->>CS: WARN — passes through, logged
    else ✅ Clean input
        IG-->>CS: PASS
    end

    Note over CS,BMI: ── STEP 2 · Hybrid Relevance Gate ───────────
    CS->>RS: bestScore(userMessage)
    RS->>VS: embed question + cosine similarity search topK×2
    RS->>BMI: tokenise question + BM25 keyword search topK×2
    VS-->>RS: ranked vector hits with similarity scores
    BMI-->>RS: ranked keyword hits with BM25 scores
    Note over RS: RRF fusion — merge both ranked lists — sort — trim to topK
    RS-->>CS: bestVectorScore from fused results
    alt 🟡 Best score below threshold 0.6
        CS-->>UI: { answer: "No relevant content found..." }
        UI-->>User: 🟡 No content badge — LLM never called
    end

    Note over SA,BMI: ── STEP 3 · Retrieve Context for LLM ────────
    CS->>SA: chat(sessionId, userMessage)
    SA->>CR: retrieve(query)
    CR->>RS: hybridSearchAsSegments(question)
    RS->>VS: vector search
    RS->>BMI: BM25 search
    VS-->>RS: vector hits
    BMI-->>RS: keyword hits
    RS-->>CR: fused top-k TextSegments
    CR-->>SA: List of Content chunks

    Note over SA,LLM: ── STEP 4 · Generate Answer ─────────────────
    SA->>LLM: SystemPrompt + session memory + fused chunks + question
    LLM-->>SA: grounded answer text
    SA-->>CS: llmAnswer

    Note over CS,OG: ── STEP 5 · Output Guard ────────────────────
    CS->>OG: check(llmAnswer)
    alt 🔴 PII in answer — credit card or SSN pattern
        OG-->>CS: BLOCK — "Sensitive data detected"
        CS-->>UI: { blocked: true }
        UI-->>User: 🔴 Blocked badge shown
    else 🟡 Low-confidence handoff phrase detected
        OG-->>CS: HANDOFF
        CS-->>UI: { handoffRequired: true, answer: text }
        UI-->>User: 🟡 Handoff badge — human agent flagged
    else ✅ Clean answer
        OG-->>CS: PASS
        CS-->>UI: { answer: text, confidence: score }
        UI-->>User: 🟣 Answer bubble with source citation
    end
```

---

## 4. Guardrail Decision Tree

Two guardrails run on every message — one before the LLM, one after.

```mermaid
flowchart TD
    START([💬 User Message arrives])

    subgraph INPUT_GUARD["🛡️  InputGuardrail — runs BEFORE LLM"]
        IG{"What kind\nof input?"}
        IB["🔴 BLOCK\nPrompt injection detected\nignore instructions · jailbreak · act as"]
        OB["🔴 BLOCK\nOff-topic request\nlottery · casino · stock price · bitcoin"]
        PW["⚠️ WARN — passes through\nPII detected in question\nCredit card or SSN pattern\nLogged for review"]
        PASS1(["✅ PASS\nClean input — proceed to retrieval"])
        IG -->|"injection pattern matched"| IB
        IG -->|"off-topic keyword matched"| OB
        IG -->|"PII pattern matched"| PW
        IG -->|"no issues found"| PASS1
        PW -->|"logged — still passes"| PASS1
    end

    subgraph LLM_BOX["🧠  RAG + LLM — SupportAssistant"]
        LLMN[["Hybrid retrieval → fused chunks\n→ prompt → OpenAI gpt-4o-mini\n→ grounded answer"]]
    end

    subgraph OUTPUT_GUARD["🛡️  OutputGuardrail — runs AFTER LLM"]
        OG{"What kind\nof output?"}
        OGB["🔴 BLOCK\nPII leaked in response\nCredit card or SSN in answer"]
        HO["🟡 HANDOFF\nLow-confidence phrase detected\nhandoffRequired set to true"]
        PASS2(["✅ PASS\nClean answer — deliver to user"])
        OG -->|"PII pattern in answer"| OGB
        OG -->|"handoff phrase matched"| HO
        OG -->|"no issues found"| PASS2
    end

    RB(["🔴 ChatResponse\nblocked: true"])
    RH(["🟡 ChatResponse\nhandoffRequired: true\nanswer included"])
    RA(["🟣 ChatResponse\nanswer: text\nconfidence: score"])

    START ==>|"check message"| IG
    PASS1 ==>|"clean — call LLM"| LLMN
    IB -.->|"blocked"| RB
    OB -.->|"blocked"| RB
    LLMN ==>|"check answer"| OG
    OGB -.->|"blocked"| RB
    HO -.->|"flagged"| RH
    PASS2 ==>|"delivered"| RA

    style START  fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style IG     fill:#fef3c7,stroke:#d97706,color:#78350f
    style IB     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style OB     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style PW     fill:#fef3c7,stroke:#d97706,color:#78350f
    style PASS1  fill:#dcfce7,stroke:#16a34a,color:#14532d
    style LLMN   fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style OG     fill:#fef3c7,stroke:#d97706,color:#78350f
    style OGB    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style HO     fill:#fef3c7,stroke:#d97706,color:#78350f
    style PASS2  fill:#dcfce7,stroke:#16a34a,color:#14532d
    style RB     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style RH     fill:#fef3c7,stroke:#d97706,color:#78350f
    style RA     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
```

---

## 5. RAG — How Questions Get Answered

This diagram shows exactly why the bot only answers from your documents.

```mermaid
flowchart TD
    subgraph STEP1["❓  Step 1 · Embed the Question"]
        Q([👤 User asks a question])
        QE["OpenAI text-embedding-3-small\nConverts question text into 1536 floats"]
        Q ==>|"question text"| QE
    end

    subgraph STEP2["🔍  Step 2 · Hybrid Search — both run in parallel"]
        direction LR
        VS["Vector Search\nCosine similarity against stored vectors\ntopK×2 candidates"]
        BMH["BM25 Keyword Search\nTerm frequency × IDF scoring\ntopK×2 candidates"]
        RRF["RRF Fusion\nalpha = bm25Weight = 0.5  ·  k = 60\nscore = alpha÷(60+bRank) + (1-alpha)÷(60+vRank)"]
        QE -->|"question vector"| VS
        QE -->|"question tokens"| BMH
        VS -->|"ranked vector hits"| RRF
        BMH -->|"ranked keyword hits"| RRF
    end

    subgraph STEP3["🚦  Step 3 · Relevance Gate"]
        BEST["Extract best raw vector score\nfrom the fused result set"]
        PASS(["✅ score >= 0.6\nProceed to LLM"])
        SKIP(["🟡 score below 0.6\nSkip LLM — return noContent"])
        BEST -->|"score >= threshold"| PASS
        BEST -->|"score below threshold"| SKIP
    end

    subgraph STEP4["📄  Step 4 · Top-k Chunks from Your Documents"]
        D1["Chunk A — vScore 0.92 ✅  Highly relevant"]
        D2["Chunk B — vScore 0.87 ✅  Highly relevant — BM25 boosted"]
        D3["Chunk C — vScore 0.71 ✅  Relevant"]
        D4["Chunk D — vScore 0.21 ❌  Below threshold — excluded"]
    end

    subgraph STEP5["🧠  Step 5 · Build LLM Prompt"]
        PR["System instruction\n+ Session memory (last N turns)\n+ Fused chunks A, B, C as context\n+ User question\n→ Sent to OpenAI gpt-4o-mini"]
    end

    subgraph STEP6["✅  Step 6 · Grounded Answer"]
        AN([Answer with source citation\nOnly facts from chunks A, B, C])
    end

    RRF -->|"fused ranked results"| BEST
    PASS -->|"retrieve top-k"| D1
    PASS -->|"retrieve top-k"| D2
    PASS -->|"retrieve top-k"| D3
    PASS -->|"excluded"| D4
    D1 -->|"inject as context"| STEP5
    D2 -->|"inject as context"| STEP5
    D3 -->|"inject as context"| STEP5
    STEP5 ==>|"complete prompt"| AN

    style STEP1 fill:#ede9ff,stroke:#6c63ff
    style Q     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style QE    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP2 fill:#f0f9ff,stroke:#0369a1
    style VS    fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style BMH   fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style RRF   fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style STEP3 fill:#fef3c7,stroke:#d97706
    style BEST  fill:#fef3c7,stroke:#d97706,color:#78350f
    style PASS  fill:#dcfce7,stroke:#16a34a,color:#14532d
    style SKIP  fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP4 fill:#e0f2fe,stroke:#0369a1
    style D1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style D2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style D3    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style D4    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style STEP5 fill:#f8fafc,stroke:#94a3b8
    style PR    fill:#f8fafc,stroke:#94a3b8,color:#1e293b
    style STEP6 fill:#dcfce7,stroke:#16a34a
    style AN    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
```

**The key rule — the LLM only sees the retrieved chunks, not your whole document library or its own training data.**

| Situation | What happens |
|---|---|
| Question matches ingested content semantically | Vector search scores high — chunks retrieved |
| Question uses exact terms / product codes / names | BM25 boosts those chunks up the fused ranking |
| Both vector and keyword signals present | RRF combines both — best chunks surface regardless of which path found them |
| Nothing scores above 0.6 (vector) | LLM skipped entirely — noContent response returned |
| Content not ingested at all | Same as above |

---

## 6. What the Bot Can and Cannot Answer

```mermaid
flowchart LR
    BOT([🤖 Aurum AI Chatbot])

    subgraph CAN["✅  Bot CAN Answer"]
        C1(["📄 Questions about\nyour uploaded PDFs"])
        C2(["🔗 Questions about\nfetched URL pages"])
        C3(["📝 Questions about\npasted text articles"])
        C4(["📚 4 built-in sample articles\nPassword · Billing · Cancellation · Support"])
        C5(["💬 Follow-up questions\nusing per-session memory"])
    end

    subgraph CANNOT["❌  Bot CANNOT Answer"]
        N1(["🚫 Content not in any\ningested document\nHandoff triggered"])
        N2(["🚫 General knowledge\nAI training data not used"])
        N3(["🚫 Scanned image PDFs\nNo selectable text"])
        N4(["🚫 JS-rendered pages\nServer gets empty HTML"])
        N5(["🚫 Blocked topics\nlottery · casino · gambling"])
    end

    BOT -->|"finds relevant chunks"| CAN
    BOT -->|"no relevant chunks found"| CANNOT

    style BOT    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style CAN    fill:#dcfce7,stroke:#16a34a
    style C1     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C2     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C3     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C4     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C5     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style CANNOT fill:#fee2e2,stroke:#dc2626
    style N1     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style N2     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style N3     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style N4     fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style N5     fill:#fee2e2,stroke:#dc2626,color:#991b1b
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
    ChatService --> SupportAssistant : "calls for RAG+LLM"
    ChatService --> RetrievalService : "gates LLM call"
    RetrievalService --> BM25Index : "keyword search"
    RetrievalService --> DocumentIngestionService
    RetrievalService ..> RetrievedChunk
    InputGuardrail ..> GuardrailResult
    OutputGuardrail ..> GuardrailResult
    DocumentIngestionService --> BM25Index : "indexes chunks"
    SampleDataLoader --> DocumentIngestionService
    LangChain4jConfig --> ChatbotProperties
    LangChain4jConfig --> RetrievalService : "wires ContentRetriever"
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
│  🔮 Aurum AI        │                                                        │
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
