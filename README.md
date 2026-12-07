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
    direction TB

    subgraph USER["👤 User — Browser"]
        U1([Open Browser\nlocalhost:8083])
        T1([Chat Tab])
        T2([Ingest Document Tab])
        U1 -->|navigates to| T1
        U1 -->|navigates to| T2
    end

    subgraph API["⚙️ Spring Boot API — Port 8083"]
        C1[ChatController\nPOST /api/chat]
        C2[DocumentController\nPOST /api/documents/ingest\nPOST /api/documents/upload\nPOST /api/documents/ingest-url\nDELETE /api/documents/clear]
    end

    subgraph CHAT_PIPE["🗨️ Chat Orchestration"]
        P1[ChatService\nOrchestrator]
    end

    subgraph INGEST_PIPE["📥 Ingestion Pipeline"]
        P2[DocumentIngestionService\nText → Chunks → Embeddings + BM25]
    end

    subgraph GUARDRAILS["🛡️ Guardrails — Input & Output"]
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

    T1 ==>|POST /api/chat — user message| C1
    T2 -->|POST /api/documents/* — file / URL / text| C2

    C1 ==>|delegates chat request| P1
    C2 -->|delegates ingestion| P2

    P1 ==>|passes user message| G1
    G1 ==>|✅ clean input| RS
    G1 -.->|🔴 blocked — injection or off-topic| C1
    RS ==>|score ≥ threshold — context ready| R1
    RS -.->|score below threshold — no relevant content| C1

    R1 ==>|build retrieval query| R2
    R2 -->|semantic search request| R3
    R2 -->|keyword search request| BM
    R3 -.->|ranked vector hits| R2
    BM -.->|ranked keyword hits| R2
    R1 ==>|system prompt + chunks + question| O1
    O1 -.->|LLM answer text| R1
    R1 ==>|passes generated answer| G2
    G2 ==>|✅ clean answer| C1
    G2 -.->|🔴 blocked or 🟡 handoff| C1

    P2 -->|chunk text for embedding| O2
    O2 -.->|1536-float vectors| R3
    P2 -->|tokenised chunk words| BM

    style USER        fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style API         fill:#fef3c7,stroke:#d97706,color:#78350f
    style CHAT_PIPE   fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style INGEST_PIPE fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style GUARDRAILS  fill:#fef3c7,stroke:#d97706,color:#78350f
    style RETRIEVAL   fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style RAG         fill:#dcfce7,stroke:#16a34a,color:#14532d
    style OPENAI      fill:#f1f5f9,stroke:#64748b,color:#1e293b
    style R3          fill:#dcfce7,stroke:#16a34a,color:#14532d
    style BM          fill:#dcfce7,stroke:#16a34a,color:#14532d
    style G1          fill:#fef3c7,stroke:#d97706,color:#78350f
    style G2          fill:#fef3c7,stroke:#d97706,color:#78350f
    style O1          fill:#f1f5f9,stroke:#64748b,color:#1e293b
    style O2          fill:#f1f5f9,stroke:#64748b,color:#1e293b
```

---

## 2. Document Ingestion Flow

This is how a document gets turned into searchable knowledge — split, embedded into vectors, and keyword-indexed — ready for the chatbot to retrieve from.

---

### 2a. Three ingestion sources

Every ingestion path leads to the same pipeline. Only the entry point differs.

```mermaid
flowchart TD
    subgraph SOURCES["📥 Three Ways to Add Knowledge"]
        S1([📄 Upload a File\nPDF · DOC · DOCX · TXT])
        S2([🔗 Paste a URL\nAny public web page])
        S3([📝 Paste Plain Text\nHelp article · policy · FAQ])
    end

    subgraph HOW["⚙️ How Each Source Enters the System"]
        H1[POST /api/documents/upload\nMultipart file upload]
        H2[POST /api/documents/ingest-url\nServer fetches the page]
        H3[POST /api/documents/ingest\nRaw text in request body]
    end

    subgraph PIPELINE["🔄 Same Pipeline for All Three Sources"]
        P1[Text Extraction\nApache Tika / raw passthrough]
        P2[Chunking\n500 tokens · 50 token overlap]
        P3[Embedding + Keyword Indexing\nOpenAI + BM25]
        P4[(Storage\nVector Store + BM25Index)]
        P1 -->|plain text ready| P2
        P2 -->|split at 500 tokens| P3
        P3 -->|save vectors + tokens| P4
    end

    S1 -->|PDF bytes / DOC / TXT| H1
    S2 -->|public URL string| H2
    S3 -->|plain text body| H3
    H1 -->|extracted text| P1
    H2 -->|fetched HTML stripped| P1
    H3 -->|text accepted as-is| P1

    style SOURCES  fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style HOW      fill:#fef3c7,stroke:#d97706,color:#78350f
    style PIPELINE fill:#dcfce7,stroke:#16a34a,color:#14532d
    style S1       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style S2       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style S3       fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style P4       fill:#dcfce7,stroke:#16a34a,color:#14532d
```

---

### 2b. Source 1 — File upload (PDF / DOC / TXT)

```mermaid
flowchart TD
    A([📄 User uploads a file\nvia drag-and-drop in UI])

    subgraph STEP1["📂 Step 1 · Extract Text"]
        B1[Apache Tika reads the file bytes]
        B2[Strips formatting — extracts plain text only]
        B3[Also reads page count from PDF metadata\nstored as 'totalPages' on each chunk]
        B1 -->|raw bytes parsed| B2
        B2 -->|plain text stream| B3
    end

    subgraph STEP2["✂️ Step 2 · Split into Chunks"]
        C1[DocumentSplitter — recursive split]
        C2[500 tokens per chunk · 50 token overlap\noverlap keeps context across chunk boundaries]
        C3[Each chunk tagged with:\ntitle · url · page number · totalPages]
        C1 -->|split at 500 tokens| C2
        C2 -->|attach metadata| C3
    end

    subgraph STEP3["🔢 Step 3 · Embed Each Chunk"]
        D1[OpenAI text-embedding-3-small API call]
        D2[Returns a vector — 1536 numbers\nthat represent the meaning of the chunk]
        D1 -->|embed via OpenAI| D2
    end

    subgraph STEP4["💾 Step 4 · Store in Two Indexes"]
        E1[(Vector Store\nInMemoryEmbeddingStore\nchunk text + vector + metadata)]
        E2[(BM25Index\nchunk text tokenized\nword frequency map per chunk)]
        E3[📁 data/embedding-store.json\nVector store saved to disk\nSurvives app restart]
        E1 -->|serialise to JSON after every ingest| E3
    end

    A -->|file bytes| STEP1
    STEP1 -->|plain text| STEP2
    STEP2 -->|chunk ready for embedding| STEP3
    D2 -->|store vector + metadata| E1
    C3 -->|index keywords| E2

    style A     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP2 fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP3 fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP4 fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

> ⚠️ Scanned PDFs (photos saved as PDF) contain no selectable text — Tika cannot extract from them. Only digital text-based PDFs work.

---

### 2c. Source 2 — URL fetch

```mermaid
flowchart TD
    A([🔗 User pastes a public URL\nand a title in the UI])

    subgraph STEP1["🌐 Step 1 · Fetch the Page"]
        B1[Java HttpClient sends GET request\nwith 15-second timeout]
        B2{HTTP status OK?}
        B1 -->|request dispatched| B2
    end

    ERR([❌ Return error response to user])

    subgraph STEP2["🔍 Step 2 · Extract Text from HTML"]
        C1[Apache Tika strips all HTML tags]
        C2[Collapses excess whitespace]
        C3[Plain text ready for chunking]
        C1 -->|tags removed| C2
        C2 -->|whitespace normalised| C3
    end

    subgraph STEP3["✂️ Step 3 · Split into Chunks"]
        D[DocumentSplitter\n500 tokens · 50 overlap\nEach chunk tagged with title + url]
    end

    subgraph STEP4["🔢 Step 4 · Embed Each Chunk"]
        E[OpenAI text-embedding-3-small\nOne API call per chunk]
    end

    subgraph STEP5["💾 Step 5 · Store in Two Indexes"]
        F1[(Vector Store\nvectors + chunk text)]
        F2[(BM25Index\nkeyword tokens)]
        F3[📁 Saved to disk]
        F1 -->|serialise to JSON after every ingest| F3
    end

    A -->|URL string submitted| STEP1
    B2 -->|❌ HTTP 4xx / 5xx| ERR
    B2 -->|✅ HTTP 200 OK| STEP2
    STEP2 -->|plain text extracted| STEP3
    STEP3 -->|chunks with metadata| STEP4
    E -->|store vector + metadata| F1
    D -->|index keywords| F2

    style A     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP2 fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP3 fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP4 fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP5 fill:#dcfce7,stroke:#16a34a,color:#14532d
    style F1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style F2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style ERR   fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style F3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

> ⚠️ JavaScript-rendered pages (SPAs, login-walled pages) return limited content — the server fetches raw HTML only, not JS-rendered output.

---

### 2d. Source 3 — Plain text paste

```mermaid
flowchart TD
    A([📝 User pastes title + URL + content\ninto the manual form in UI])

    subgraph STEP1["✅ Step 1 · Validate Input"]
        B1{Content blank?}
        B2[Return 400 error]
        B3[Text accepted as-is — no extraction needed]
        B1 -->|Yes — empty body| B2
        B1 -->|No — text present| B3
    end

    subgraph STEP2["✂️ Step 2 · Split into Chunks"]
        C[DocumentSplitter\n500 tokens · 50 overlap\nEach chunk tagged with title + url]
    end

    subgraph STEP3["🔢 Step 3 · Embed Each Chunk"]
        D[OpenAI text-embedding-3-small\nOne API call per chunk]
    end

    subgraph STEP4["💾 Step 4 · Store in Two Indexes"]
        E1[(Vector Store\nvectors + chunk text)]
        E2[(BM25Index\nkeyword tokens)]
        E3[📁 Saved to disk]
        E1 -->|serialise to JSON after every ingest| E3
    end

    A -->|form submitted| STEP1
    B3 -->|validated text| STEP2
    STEP2 -->|chunks with metadata| STEP3
    D -->|store vector + metadata| E1
    C -->|index keywords| E2

    style A     fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP1 fill:#fef3c7,stroke:#d97706,color:#78350f
    style STEP2 fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style STEP3 fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style STEP4 fill:#dcfce7,stroke:#16a34a,color:#14532d
    style B2    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style E1    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E2    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style E3    fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
```

---

### 2e. What the two storage indexes hold

After every ingest — regardless of source — each chunk lands in both stores simultaneously.

```mermaid
flowchart LR
    CHUNK([One chunk of text\ne.g. 'To reset your password go to login...'])

    subgraph VECTOR["💾 Vector Store — Semantic Search"]
        V1[text-embedding-3-small converts\nthe chunk to 1536 numbers]
        V2[(InMemoryEmbeddingStore\n0.021 · -0.14 · 0.87 · ...\n+ chunk text\n+ metadata)]
        V3[📁 data/embedding-store.json\nPersisted after every ingest]
        V1 -->|1536-float array| V2
        V2 -->|serialise to JSON| V3
    end

    subgraph BM25["📋 BM25Index — Keyword Search"]
        B1[Tokenizer splits text into words\n'reset' 'password' 'go' 'login']
        B2[Counts how often each word appears\nin this chunk and across all chunks]
        B3[(BM25Index\nreset: 2 · password: 3\nIn-memory only\nRebuilt on restart)]
        B1 -->|word frequency map| B2
        B2 -->|stored in DocEntry| B3
    end

    CHUNK ==>|embed + store| VECTOR
    CHUNK ==>|tokenise + index| BM25

    style CHUNK  fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style VECTOR fill:#dcfce7,stroke:#16a34a,color:#14532d
    style BM25   fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style V2     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style V3     fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style B3     fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
```

| | Vector Store | BM25 Index |
|---|---|---|
| **What it stores** | Chunk text + 1536-number vector + metadata | Chunk text + word frequency map |
| **Used for** | Semantic similarity search | Exact keyword search |
| **Good at finding** | Meaning and context | Exact words, names, codes, emails |
| **Persisted to disk?** | ✅ Yes — `data/embedding-store.json` | ❌ No — rebuilt in memory on restart |
| **Survives restart?** | ✅ Yes | ❌ No — re-ingestion needed after restart |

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
    participant CR as 🔄 ContentRetriever
    participant LLM as ☁️ OpenAI LLM
    participant OG as 🛡️ OutputGuardrail

    User->>UI: Types a question
    UI->>CC: POST /api/chat { sessionId, message }
    CC->>CS: chat(request)

    Note over CS,IG: ── STEP 1: Check the input ──
    CS->>IG: check(userMessage)

    alt 🔴 Prompt injection detected
        IG-->>CS: BLOCK — injection pattern matched
        CS-->>UI: blocked:true · "Prompt injection detected"
        UI-->>User: 🔴 Red blocked badge
    else 🔴 Off-topic keyword
        IG-->>CS: BLOCK — off-topic keyword matched
        CS-->>UI: blocked:true · "Unrelated topic"
        UI-->>User: 🔴 Red blocked badge
    else ⚠️ PII in question
        IG-->>CS: WARN — PII detected, passes through
    else ✅ Clean input
        IG-->>CS: PASS — no issues found
    end

    Note over CS,RS: ── STEP 2: Hybrid relevance gate ──
    CS->>RS: bestScore(userMessage)
    RS->>VS: vector search — topK×2 candidates
    RS->>BM: BM25 keyword search — topK×2 candidates
    VS-->>RS: ranked vector hits
    BM-->>RS: ranked keyword hits
    Note over RS: RRF fusion → sort → topK
    RS-->>CS: bestVectorScore returned

    alt 🟡 Score below threshold (0.6)
        CS-->>UI: noContent response — score too low
        UI-->>User: 🟡 No relevant content found
    end

    Note over SA,CR: ── STEP 3: Retrieve context for LLM ──
    CS->>SA: chat(sessionId, message)
    SA->>CR: retrieve(query) — hybrid search
    CR->>RS: hybridSearchAsSegments(query)
    RS->>VS: semantic search — topK candidates
    RS->>BM: keyword search — topK candidates
    VS-->>RS: vector hit segments
    BM-->>RS: keyword hit segments
    RS-->>CR: RRF-fused top-k segments
    CR-->>SA: fused top-k chunks as context

    Note over SA,LLM: ── STEP 4: Generate answer ──
    SA->>LLM: SystemPrompt + Session Memory + Fused Chunks + Question
    LLM-->>SA: answer (grounded in chunks only)
    SA-->>CS: llmAnswer

    Note over CS,OG: ── STEP 5: Check the output ──
    CS->>OG: check(llmAnswer)

    alt 🔴 PII in answer (credit card / SSN)
        OG-->>CS: BLOCK — sensitive data detected
        CS-->>UI: blocked:true · "Sensitive data removed"
        UI-->>User: 🔴 Red blocked badge
    else 🟡 Low-confidence handoff phrase
        OG-->>CS: HANDOFF — low-confidence phrase found
        CS-->>UI: handoffRequired:true + answer
        UI-->>User: 🟡 Yellow handoff badge
    else ✅ Clean answer
        OG-->>CS: PASS — answer safe to deliver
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

    subgraph INPUT_GUARD["🛡️ InputGuardrail — Runs BEFORE LLM"]
        IG{Check input}
        IG -->|🔴 Injection pattern matched\nignore / jailbreak / act as| IB[🔴 BLOCK\nPrompt injection]
        IG -->|🔴 Off-topic keyword matched\nlottery / casino / bitcoin price| OB[🔴 BLOCK\nOff-topic request]
        IG -->|⚠️ PII detected\ncredit card / SSN| PW[⚠️ WARN\nPasses through\nLogged for review]
        IG -->|✅ No patterns matched| PASS1
        PW -->|⚠️ logged, then forwarded| PASS1
    end

    PASS1([✅ PASS — to LLM]) ==> LLM

    subgraph LLM_BOX["🧠 RAG + LLM Processing"]
        LLM[[SupportAssistant\nRetrieves chunks → generates answer]]
    end

    LLM ==> OG

    subgraph OUTPUT_GUARD["🛡️ OutputGuardrail — Runs AFTER LLM"]
        OG{Check output}
        OG -->|🔴 PII in response\ncredit card / SSN leaked| OGB[🔴 BLOCK\nSensitive data removed]
        OG -->|🟡 Exact handoff phrase found\ni'm not sure – let me connect| HO[🟡 HANDOFF\nhandoffRequired: true]
        OG -->|✅ No issues found| PASS2
    end

    PASS2([✅ PASS — answer delivered])

    IB  --> RB([ChatResponse\nblocked: true])
    OB  --> RB
    OGB --> RB
    HO  --> RH([ChatResponse\nhandoffRequired: true])
    PASS2 --> RA([ChatResponse\nanswer: text ✅])

    style IB    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style OB    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style OGB   fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style PW    fill:#fef3c7,stroke:#d97706,color:#78350f
    style HO    fill:#fef3c7,stroke:#d97706,color:#78350f
    style PASS1 fill:#dcfce7,stroke:#16a34a,color:#14532d
    style PASS2 fill:#dcfce7,stroke:#16a34a,color:#14532d
    style RB    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style RH    fill:#fef3c7,stroke:#d97706,color:#78350f
    style RA    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style LLM   fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
```

---

## 5. RAG — How Questions Get Answered

This diagram shows exactly why the bot only answers from your documents.

```mermaid
flowchart TD
    subgraph QUERY["❓ Step 1 — Embed the Question"]
        Q([User asks a question])
        QE[OpenAI Embedding Model\nConverts question into a vector]
        Q -->|question text| QE
    end

    subgraph HYBRID["🔍 Step 2 — Hybrid Search"]
        direction LR
        VS[Vector Search\nCosine similarity\ntopK×2 candidates]
        BM[BM25 Keyword Search\nTerm frequency + IDF\ntopK×2 candidates]
        RRF[RRF Fusion\nα=bm25Weight · k=60\nScore = α÷60+bRank + 1-α÷60+vRank]
        QE -->|question vector| VS
        QE -->|question tokens| BM
        VS -->|ranked vector hits| RRF
        BM -->|ranked keyword hits| RRF
    end

    subgraph GATE["🚦 Step 3 — Relevance Gate"]
        BEST[Best vector score\nfrom fused results]
        BEST -->|score ≥ 0.6 — relevant content found| PASS[✅ Proceed to LLM]
        BEST -->|score below 0.6 — nothing useful found| SKIP[🟡 Skip LLM\nReturn noContent]
    end

    RRF -->|top-k fused results| BEST

    subgraph STORE["💾 Step 3b — Top-k Chunks After Gate"]
        D1[Chunk A · vScore 0.92 ✅\nHighly relevant]
        D2[Chunk B · vScore 0.87 ✅\nHighly relevant — BM25 boosted]
        D3[Chunk C · vScore 0.71 ✅\nRelevant]
        D4[Chunk D · vScore 0.21\nBelow threshold]
    end

    EXCL([❌ Excluded from context])

    PASS -->|passes threshold| D1
    PASS -->|passes threshold| D2
    PASS -->|passes threshold| D3
    PASS -->|below threshold| D4
    D4 -->|❌ excluded — score too low| EXCL

    subgraph PROMPT["🧠 Step 4 — Build LLM Prompt"]
        PR[System instruction + Session memory\n+ Fused chunks A, B, C\n+ User question\nSent to OpenAI gpt-4o-mini]
    end

    D1 -->|injected as context| PROMPT
    D2 -->|injected as context| PROMPT
    D3 -->|injected as context| PROMPT

    subgraph RESULT["✅ Step 5 — Grounded Answer"]
        AN([Answer with source citation\nOnly from chunks A, B, C])
    end

    PROMPT -->|grounded answer generated| AN

    style QUERY   fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style HYBRID  fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style GATE    fill:#fef3c7,stroke:#d97706,color:#78350f
    style STORE   fill:#e0f2fe,stroke:#0369a1,color:#0c4a6e
    style PROMPT  fill:#f0f9ff,stroke:#0369a1,color:#0c4a6e
    style RESULT  fill:#dcfce7,stroke:#16a34a,color:#14532d
    style D4      fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style EXCL    fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style SKIP    fill:#fef3c7,stroke:#d97706,color:#78350f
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
    BOT([🤖 Aurum AI Chatbot])

    subgraph CAN["✅ Bot CAN Answer"]
        C1([✅ Questions about\nyour uploaded PDFs])
        C2([✅ Questions about\nfetched URL pages])
        C3([✅ Questions about\npasted text articles])
        C4([✅ 4 built-in sample articles\nPassword · Billing\nCancellation · Support hours])
        C5([✅ Follow-up questions\nusing session memory])
    end

    subgraph CANNOT["❌ Bot CANNOT Answer"]
        N1([❌ Content not in any ingested document\n→ Handoff triggered])
        N2([❌ General knowledge\nno AI training data used])
        N3([❌ Scanned image PDFs\nno text to extract])
        N4([❌ JS-rendered pages behind login\nserver fetch gets empty HTML])
        N5([❌ Blocked topics\nlottery · casino · gambling])
    end

    BOT -->|answers from ingested knowledge| CAN
    BOT -->|cannot help — scope boundary| CANNOT

    style BOT    fill:#ede9ff,stroke:#6c63ff,color:#1e1b4b
    style CAN    fill:#dcfce7,stroke:#16a34a,color:#14532d
    style CANNOT fill:#fee2e2,stroke:#dc2626,color:#991b1b
    style C1     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C2     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C3     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C4     fill:#dcfce7,stroke:#16a34a,color:#14532d
    style C5     fill:#dcfce7,stroke:#16a34a,color:#14532d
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
