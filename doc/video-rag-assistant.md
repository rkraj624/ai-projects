# AI Revision YouTube Video RAG — Quick Guide

Source files:
- [TranscriptionService.java](../src/main/java/learning/gen/ai/services/TranscriptionService.java)
- [AudioTranscriptChunkingService.java](../src/main/java/learning/gen/ai/services/AudioTranscriptChunkingService.java)
- [TranscriptionController.java](../src/main/java/learning/gen/ai/controller/TranscriptionController.java)
- [TranscriptChunk.java](../src/main/java/learning/gen/ai/model/TranscriptChunk.java)
- [index.html](../src/main/resources/static/index.html)
- [application.properties](../src/main/resources/application.properties)

---

## 1. What It Does

Turns a 30-minute YouTube lecture (`sPounA3bkJk`) into an interactive **Q&A + timestamp jump** assistant:
1. You ask any question in the browser (`http://localhost:8080/`).
2. Spring AI finds the most relevant transcript chunks in **Qdrant (`ai-revision`)**.
3. **Groq (`openai/gpt-oss-120b`)** answers using only those chunks.
4. The embedded YouTube player **jumps straight to the matching `MM:SS` timestamp** and plays.

---

## 2. Visual Flow

### A. Ingest Flow (`POST /api/audio/ingest`)

```mermaid
flowchart TD
    A["audio1.mp3"] --> B["Groq Whisper\n(whisper-large-v3)"]
    B --> C["transcription.json /\nhinglish_transcription.json"]
    C --> D["Chunk into ≤75s\nsegments"]
    D --> E["Embed locally\n(all-MiniLM-L6-v2, 384-dim)"]
    E --> F[("Qdrant:\nai-revision")]
```

### B. Query & Video Jump Flow (`POST /api/audio/ask`)

```mermaid
flowchart TD
    Q["User question\n(index.html)"] --> S["Qdrant search\ntopK=4, thresholdAll"]
    S --> C["Format chunks\n[MM:SS - MM:SS] text"]
    C --> L["Groq LLM\n(ChatClient)"]
    L --> R["VideoAskResponse JSON\nanswer + startTime"]
    R --> Y["YouTube iframe\n?start=SEC&autoplay=1"]
```

---

## 3. Step-by-Step Breakdown

### Step 1 — Transcribe Audio (`TranscriptionService.transcribeAudio`)
- Sends `/Users/rkraj/Desktop/gen/audio1.mp3` as multipart form-data to Groq Whisper (`whisper-large-v3`, `response_format=verbose_json`, `timestamp_granularities[]=segment`).
- Prompts Whisper to output Roman-script Hinglish while keeping technical terms in English.
- Saves the JSON output to `src/main/resources/hinglish_transcription.json`.

### Step 2 — Chunk into 75s Windows (`AudioTranscriptChunkingService.doChunk`)
- Reads `segments` from either `transcription.json` (default) or `hinglish_transcription.json`.
- Skips invalid/empty segments and groups consecutive segments until `segEnd - chunkStart > 75.0`.
- Preserves exact segment boundaries (never cuts mid-segment) and attaches the real YouTube `videoId` (`sPounA3bkJk`) to every `TranscriptChunk`.

```java
if (segEnd - chunkStart > CHUNK_DURATION_SECONDS) {
    chunks.add(new TranscriptChunk(videoId, chunkStart, chunkEnd, textBuilder.toString()));
    chunkStart = segStart;
    chunkEnd = segEnd;
    textBuilder.setLength(0);
    textBuilder.append(segText);
}
```

### Step 3 — Embed & Store in Qdrant (`TranscriptionService.embedAndIngest`)
- Validates the requested filename against an allowlist: `transcription.json`, `hinglish_transcription.json`.
- Deletes and recreates Qdrant collection **`ai-revision`** (`size=384`, `Cosine`) so Devanagari and Hinglish chunks never mix.
- Assigns a **deterministic UUID** (`videoId:startTime:source`) and stores metadata: `videoId`, `startTime`, `endTime`, `source`.
- Embeds all chunks locally using the cached ONNX model (`~/.cache/spring-ai-transformers`) and inserts them via `dataVectorStore.add(documents)`.

### Step 4 — Timestamp-Aware RAG (`TranscriptionService.ask`)
- Queries Qdrant with `.topK(topK)` and `.similarityThresholdAll()` so low cross-script scores are never dropped.
- Formats each match as `[MM:SS - MM:SS] <transcript text>` and sends it to Groq via `ChatClient`.
- Returns structured JSON (`VideoAskResponse`) using the top match's exact `startTime` / `endTime` (no brittle regex parsing):
  ```json
  {
    "answer": "...",
    "videoId": "sPounA3bkJk",
    "startTime": 240.5,
    "endTime": 312.0,
    "timestampLabel": "04:00",
    "activeSource": "transcription.json",
    "matchCount": 4,
    "matches": []
  }
  ```

### Step 5 — Single-Page Frontend (`src/main/resources/static/index.html`)
- Served directly by Spring Boot at `http://localhost:8080/` (no React build step, no CORS).
- Includes:
  - Embedded YouTube player (`sPounA3bkJk`)
  - Dropdown + **Ingest to Qdrant** button to switch between `transcription.json` and `hinglish_transcription.json`
  - Question input box + starter chips + loading/error status
  - Answer box + **Play at MM:SS** button (auto-seeks on every answer)
  - Clickable list of matched chunks (`▶ MM:SS – MM:SS`, similarity score, snippet)

---

## 4. Config & Endpoints Cheat Sheet

### `application.properties`
```properties
video.youtube.id=sPounA3bkJk
video.transcript.file=transcription.json
spring.ai.model.embedding=transformers
spring.ai.embedding.transformer.cache.directory=${user.home}/.cache/spring-ai-transformers
spring.ai.vectorstore.qdrant.host=localhost
spring.ai.vectorstore.qdrant.port=6334
spring.ai.vectorstore.qdrant.dimensions=384
```

### REST Endpoints (`TranscriptionController` — `/api/audio`)

| Method & Path | Purpose |
|---|---|
| `GET /api/audio/config` | Returns `{ videoId, activeSource }` |
| `POST /api/audio/transcribe` | Transcribes `audio1.mp3` → `hinglish_transcription.json` |
| `GET /api/audio?source=...` | Preview ~75s `TranscriptChunk` list |
| `POST /api/audio/ingest?source=...` | Replaces `ai-revision` with embedded chunks from the selected file |
| `POST /api/audio/ask?topK=4` | Body `{"message": "..."}` → `VideoAskResponse` JSON |

```bash
# Ingest hinglish transcript instead of default
curl -X POST "http://localhost:8080/api/audio/ingest?source=hinglish_transcription.json"

# Ask a question
curl -X POST "http://localhost:8080/api/audio/ask?topK=4" \
  -H "Content-Type: application/json" \
  -d '{"message": "What is temperature in LLM?"}'
```

---

## 5. Quick Gotchas

- **Separate collections:** `ai-revision` (video), `movie-data` (movies), and `knowledge` (Gita) each use their own Qdrant collection/store.
- **Switching transcripts:** re-ingesting deletes & recreates `ai-revision`, preventing mixed Devanagari + Hinglish chunks.
- **Embeddings & language:** `all-MiniLM-L6-v2` favors English/Roman script — if `transcription.json` (Devanagari) gives weak matches, switch the dropdown to `hinglish_transcription.json` and click **Ingest to Qdrant**.
- **YouTube seek:** updates iframe `src` to `?start=<seconds>&autoplay=1&rel=0`.
- **Qdrant port:** always `6334` (gRPC), not `6333` (HTTP/dashboard).
