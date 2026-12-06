# Support Chatbot with Guardrails
### LangChain4j + Spring Boot + OpenAI

A production-skeleton support chatbot that answers from help-center articles,
blocks off-topic and unsafe requests, detects low-confidence answers, and
hands off to a human agent when needed.

---

## Architecture

```
User message
    ↓
InputGuardrail   (off-topic / prompt injection / PII check)
    ↓
SupportAssistant (LangChain4j AiService → RAG retrieval → OpenAI LLM)
    ↓
OutputGuardrail  (PII leakage / low-confidence / competitor check)
    ↓
ChatResponse     (answer | blocked | handoff)
```

## Key components

| Class | Responsibility |
|---|---|
| `SupportAssistant` | LangChain4j `@AiService` – RAG + LLM, one memory per session |
| `ChatService` | Orchestrates guardrails + assistant |
| `InputGuardrail` | Blocks off-topic, injection attempts, PII in input |
| `OutputGuardrail` | Blocks PII leakage, flags low-confidence for handoff |
| `DocumentIngestionService` | Splits + embeds + stores help articles |
| `SampleDataLoader` | Loads 4 sample articles at startup |
| `LangChain4jConfig` | Wires EmbeddingStore + ContentRetriever |

## Quick start

### Prerequisites
- Java 17+
- Maven 3.8+
- An OpenAI API key

### Run

```bash
export OPEN_AI_PASS_KEY=sk-...
mvn spring-boot:run
```

The app starts on **port 8083**.

### Chat

```bash
curl -X POST http://localhost:8083/api/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"user-1","message":"How do I reset my password?"}'
```

### Ingest a custom article

```bash
curl -X POST http://localhost:8083/api/documents/ingest \
  -H "Content-Type: application/json" \
  -d '{
    "title":   "Shipping Policy",
    "url":     "https://help.example.com/shipping",
    "content": "We ship to all 50 US states. Standard delivery takes 5-7 business days..."
  }'
```

## Guardrail behaviour

| Scenario | Response |
|---|---|
| Normal support question | Answer with article citations |
| Off-topic question (weather, crypto, etc.) | `blocked: true` |
| Prompt injection attempt | `blocked: true` |
| Low-confidence LLM answer | `handoffRequired: true` |
| PII detected in LLM output | `blocked: true` |

## Swapping the vector store

Replace `InMemoryEmbeddingStore` in `LangChain4jConfig` with:

```java
// Chroma
ChromaEmbeddingStore.builder().baseUrl("http://localhost:8000").build()

// Qdrant
QdrantEmbeddingStore.builder().host("localhost").port(6334).build()

// pgvector (requires langchain4j-pgvector dependency)
PgVectorEmbeddingStore.builder().datasource(dataSource).build()
```

## Comparison with the Spring AI version

| Feature | This repo (LangChain4j) | springboot-rag (Spring AI) |
|---|---|---|
| AI framework | LangChain4j 0.36 | Spring AI 1.0.0-M6 |
| AiService interface | `@AiService` + `@SystemMessage` | `ChatClient` + `Advisor` |
| Memory | `@MemoryId` per session | `MessageWindowChatMemory` |
| Guardrails | Custom `InputGuardrail` / `OutputGuardrail` | Custom advisor chain |
| Vector store | In-memory (swappable) | In-memory / pgvector |
| Spring integration | Via `langchain4j-spring-boot-starter` | Native Spring AI auto-config |
