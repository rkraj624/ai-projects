# `QdrantFilterService` — Quick Revision Guide

Source files covered:
- [QdrantFilterService.java](../src/main/java/learning/gen/ai/services/QdrantFilterService.java)
- [MovieController.java](../src/main/java/learning/gen/ai/controller/MovieController.java)
- [Movie.java](../src/main/java/learning/gen/ai/model/Movie.java)
- [QdrantConfig.java](../src/main/java/learning/gen/ai/config/QdrantConfig.java)
- [data.json](../src/main/resources/data.json) (1,000 world movies)
- [application.properties](../src/main/resources/application.properties)

---

## 1. What Are We Trying to Do?

Build a **Metadata-Filtered RAG (Retrieval-Augmented Generation)** pipeline over 1,000 movies using:
- **Embeddings (local):** `all-MiniLM-L6-v2` via Spring AI Transformers (`384`-dimensional vectors, cached at `~/.cache/spring-ai-transformers`)
- **Vector DB (local):** Qdrant over gRPC (`localhost:6334`), collection **`movie-data`**
- **LLM (remote):** Groq (`openai/gpt-oss-120b`) via OpenAI-compatible `ChatClient`

Unlike plain vector search, **filtered vector search** narrows candidates using exact/range metadata filters (`genre`, `country`, `language`, `year`, `rating`) *before* ranking by cosine similarity — then feeds only those matching movies as context to the LLM.

**Ingest Flow (`POST /api/movies/ingest`):**

```mermaid
flowchart TD
    A["data.json (1000 movies)"] --> B["Jackson 3 -> Movie[]"]
    B --> C["Create 'movie-data' if missing\n+ 5 payload indexes"]
    C --> D["Build Document\nUUID + text + lowercase metadata"]
    D --> E["Embed locally (384-dim)\nbatches of 100"]
    E --> F[("Qdrant: movie-data")]
```

**Query Flow (`GET /api/movies/search` or `POST /api/movies/ask`):**

```mermaid
flowchart TD
    G["Query + optional filters"] --> H["FilterExpressionBuilder (AND)"]
    H --> I["Qdrant search\ntopK + thresholdAll"]
    I --> J["Format movie context"]
    J --> K["Groq LLM (ChatClient)"]
    K --> L["MovieAskResponse JSON"]
```

---

## 2. Step-by-Step Code Walkthrough

### Step 1: Data Models (Records) & Constants

```java
public record MovieSearchResult(Double score, String text, Map<String, Object> metadata) {}

public record MovieAskResponse(String answer, int matchCount, List<MovieSearchResult> matches) {}

private static final Logger log = LoggerFactory.getLogger(QdrantFilterService.class);
private static final int BATCH_SIZE = 100;
private final String collectionName = "movie-data";
```

- **`MovieSearchResult`**: holds one Qdrant hit — cosine similarity `score`, embedded `text`, and payload `metadata`.
- **`MovieAskResponse`**: structured JSON response so you can read the LLM `answer` *and* immediately inspect how many Qdrant matches (`matchCount`) and which movies (`matches`) were fed into the prompt.
- **`BATCH_SIZE = 100`**: uploads 1,000 movies as 10 batches of 100 to avoid oversized gRPC requests or timeouts.
- **`collectionName = "movie-data"`**: separate from the `knowledge` collection used by `QdrantRagService` (Bhagavad Gita).

---

### Step 2: Constructor — Dedicated `QdrantVectorStore`

```java
public QdrantFilterService(
        QdrantClient qdrantClient,
        EmbeddingModel embeddingModel,
        ChatClient.Builder chatClientBuilder,
        @Value("${spring.ai.vectorstore.qdrant.dimensions:384}") int embeddingSize) {
    this.qdrantClient = qdrantClient;
    this.chatClient = chatClientBuilder.build();
    this.embeddingSize = embeddingSize;
    this.movieVectorStore = QdrantVectorStore.builder(qdrantClient, embeddingModel)
            .collectionName(collectionName)
            .dimensions(embeddingSize)
            .initializeSchema(false)
            .build();
}
```

| Line / Option | What It Does |
|---|---|
| `QdrantClient` | Injected gRPC client bean from `QdrantConfig` (`localhost:6334`, `checkCompatibility=false`). |
| `EmbeddingModel` | Local `TransformersEmbeddingModel` (`all-MiniLM-L6-v2`). OpenAI embedding auto-config is disabled via `spring.ai.model.embedding=transformers`. |
| `ChatClient.Builder` | Spring AI fluent client configured to talk to Groq (`https://api.groq.com/openai/v1`). |
| `QdrantVectorStore.builder(...)` | **Crucial:** builds a *dedicated* `VectorStore` pointing at **`movie-data`**. Injecting the default `VectorStore` bean would have pointed at `knowledge` (`spring.ai.vectorstore.qdrant.collection-name=knowledge`). |
| `.initializeSchema(false)` | Defers collection creation to `ingest()`, which also creates payload indexes. |

---

### Step 3: `ingest()` — Create Collection (If Missing) & Payload Indexes

```java
Collections.VectorParams vectorParams = Collections.VectorParams.newBuilder()
        .setSize(embeddingSize)
        .setDistance(Collections.Distance.Cosine)
        .build();
if (!Boolean.TRUE.equals(qdrantClient.collectionExistsAsync(collectionName).get())) {
    qdrantClient.createCollectionAsync(collectionName, vectorParams).get();
}

createPayloadIndex("genre", PayloadSchemaType.Keyword);
createPayloadIndex("country", PayloadSchemaType.Keyword);
createPayloadIndex("language", PayloadSchemaType.Keyword);
createPayloadIndex("year", PayloadSchemaType.Integer);
createPayloadIndex("rating", PayloadSchemaType.Float);
```

- **`VectorParams`**: tells Qdrant every vector has length `384` and uses **Cosine** distance.
- **`if (!collectionExistsAsync(...)) createCollectionAsync(...)`**:
  - We *avoid* `recreateCollectionAsync()` because `io.qdrant:client:1.18.0` calls `deleteCollectionAsync()` unconditionally — throwing `QdrantException: Collection 'movie-data' could not be deleted` when the collection doesn't exist yet.
  - Using `create-if-not-exists` preserves existing data on repeat runs.
- **`createPayloadIndex(...)`**:
  - **`Keyword`** (`genre`, `country`, `language`): fast exact-match filtering on strings.
  - **`Integer`** (`year`): fast numeric range filtering (`>=`, `<=`, etc.).
  - **`Float`** (`rating`): fast decimal range filtering (`>= 8.0`, etc.).
  - Runs outside the `if` block because creating an already-existing payload index in Qdrant is idempotent.
- **`.get()`**: blocks on Qdrant's Guava `ListenableFuture` until Qdrant finishes each async gRPC operation.

---

### Step 4: Load `data.json` into `Movie` Records

```java
private List<Movie> readMovies() throws IOException {
    ObjectMapper objectMapper = new ObjectMapper();
    try (InputStream inputStream = new ClassPathResource("data.json").getInputStream()) {
        Movie[] movies = objectMapper.readValue(inputStream, Movie[].class);
        return movies == null ? List.of() : List.of(movies);
    }
}
```

- Uses **Jackson 3** (`tools.jackson.databind.ObjectMapper`, bundled with Spring Boot 4.2.1).
- Deserializes straight into `Movie[]` (typed Java record `learning.gen.ai.model.Movie`) instead of brittle `JsonNode.get("...").asString()` lookups.
- `try (...)` closes the `InputStream` automatically.

---

### Step 5: Build Documents (Lowercase Metadata + Deterministic UUIDs) & Batch Upsert

```java
List<Document> documents = new ArrayList<>(movies.size());
for (Movie movie : movies) {
    Map<String, Object> metadata = new LinkedHashMap<>();
    metadata.put("title", movie.title());
    metadata.put("genre", normalize(movie.genre()));
    metadata.put("country", normalize(movie.country()));
    metadata.put("language", normalize(movie.language()));
    metadata.put("year", movie.year());
    metadata.put("rating", movie.rating());

    String id = UUID.nameUUIDFromBytes(movie.title().getBytes(StandardCharsets.UTF_8)).toString();
    documents.add(new Document(id, movie.title() + " — " + movie.description(), metadata));
}

for (int i = 0; i < documents.size(); i += BATCH_SIZE) {
    int end = Math.min(i + BATCH_SIZE, documents.size());
    movieVectorStore.add(documents.subList(i, end));
}
```

| Line | Why It Matters |
|---|---|
| `normalize(...)` (`trim().toLowerCase(Locale.ROOT)`) | Qdrant `Keyword` matching is **exact and case-sensitive**. Storing lowercase means `india`, `India`, and `INDIA` all match cleanly after normalizing query params too. |
| `UUID.nameUUIDFromBytes(movie.title()...)` | Generates the **same UUID** for the same movie title every time → re-running `/ingest` **upserts** (updates in place) instead of creating duplicate movies. |
| `movie.title() + " — " + movie.description()` | Text that gets embedded into the 384-dim vector (stored under Qdrant payload field `doc_content` by Spring AI). |
| `movieVectorStore.add(subList)` | Automatically embeds each batch locally with `TransformersEmbeddingModel` and upserts points into Qdrant `movie-data`. |

---

### Step 6: `searchWithFilter(...)` — Build Qdrant Filter & Run Similarity Search

```java
FilterExpressionBuilder b = new FilterExpressionBuilder();
FilterExpressionBuilder.Op filter = null;

if (hasText(genre))    filter = combineAnd(b, filter, b.eq("genre", normalize(genre)));
if (hasText(country))  filter = combineAnd(b, filter, b.eq("country", normalize(country)));
if (hasText(language)) filter = combineAnd(b, filter, b.eq("language", normalize(language)));
if (minYear != null)   filter = combineAnd(b, filter, b.gte("year", minYear));
if (minRating != null) filter = combineAnd(b, filter, b.gte("rating", minRating));

SearchRequest.Builder requestBuilder = SearchRequest.builder()
        .query(query)
        .topK(topK)
        .similarityThresholdAll();
if (filter != null) {
    requestBuilder.filterExpression(filter.build());
}

List<MovieSearchResult> results = movieVectorStore.similaritySearch(requestBuilder.build()).stream()
        .map(doc -> new MovieSearchResult(doc.getScore(), doc.getText(), doc.getMetadata()))
        .toList();
```

- **`FilterExpressionBuilder`**: Spring AI's portable filter DSL — translated internally to Qdrant gRPC `Common.Filter` by `QdrantFilterExpressionConverter`.
- **`b.eq(...)`**: exact match (used for lowercase `Keyword` fields).
- **`b.gte(...)`**: greater-than-or-equal (used for numeric `Integer`/`Float` fields).
- **`combineAnd(...)`**: chains only the provided filters with `AND`; leaves `filter == null` when no filters are supplied (unfiltered search).
- **`.similarityThresholdAll()`**: disables Spring AI's default `0.0` threshold so vague queries (e.g., `"can you give me top 5 movies"`) don't silently drop valid matches with low/negative cosine similarity.
- **`log.info(...)`**: logs the exact query, decoded filter values, and match count — immediately spots URL encoding or empty-collection issues.

---

### Step 7: `askWithFilter(...)` & `askLlm(...)` — Complete RAG Pipeline

```java
List<MovieSearchResult> results = searchWithFilter(
        question, topK, genre, country, language, minYear, minRating);

if (results.isEmpty()) {
    return new MovieAskResponse(
            "No matching movies found in Qdrant collection '" + collectionName + "' for the given query/filters.",
            0,
            List.of());
}

String context = results.stream()
        .map(this::formatMovieContext)
        .collect(Collectors.joining("\n"));

String answer = askLlm(question, context);
return new MovieAskResponse(answer, results.size(), results);
```

- **Short-circuit on 0 matches**: skips the Groq call and clearly reports `matchCount: 0` instead of returning a confusing LLM refusal.
- **`formatMovieContext(...)`**: includes both the embedded text and metadata (`genre`, `country`, `language`, `year`, `rating`) so the LLM can answer metadata-based questions accurately.
- **`askLlm(...)`**: builds the grounded prompt (`Answer using only the movie information provided below...`) and invokes Groq via `chatClient.prompt().user(prompt).call().content()`.

---

## 3. REST Endpoints Cheat Sheet (`MovieController`)

| Method & Path | Query Params | Body | Purpose |
|---|---|---|---|
| `POST /api/movies/ingest` | — | — | Create `movie-data` (if missing), ensure indexes, embed & upsert `data.json` |
| `GET /api/movies/search` | `query` (required), `topK` (default `3`), `genre`, `country`, `language`, `minYear`, `minRating` | — | Vector search + optional filters |
| `POST /api/movies/ask` | `topK` (default `3`), `genre`, `country`, `language`, `minYear`, `minRating` | `{"message": "..."}` | Full filtered RAG pipeline → `MovieAskResponse` JSON |

```bash
# 1. Ingest all 1,000 movies
curl -X POST http://localhost:8080/api/movies/ingest

# 2. Check collection point count (Qdrant REST API)
curl http://localhost:6333/collections/movie-data

# 3. Filtered search (case-insensitive)
curl "http://localhost:8080/api/movies/search?query=family%20conflict&topK=5&country=india&minYear=2010&minRating=8.0"

# 4. Filtered RAG ask
curl --request POST \
  --url 'http://localhost:8080/api/movies/ask?topK=5&genre=thriller&country=South%20Korea' \
  --header 'Content-Type: application/json' \
  --data '{"message": "can you give me top 5 movies"}'
```

---

## 4. Python Script → Spring Boot Mapping

| Python Script | Spring Boot Equivalent |
|---|---|
| `QdrantClient(url=..., api_key=...)` | `QdrantConfig` bean (`localhost:6334` gRPC) |
| `collection_exists` / `create_collection` | `collectionExistsAsync` / `createCollectionAsync` |
| `create_payload_index(KEYWORD)` | `createPayloadIndexAsync` (`Keyword`, `Integer`, `Float`) |
| `json.load(f)` | `readMovies()` via Jackson 3 → `Movie[]` |
| `SentenceTransformer("all-MiniLM-L6-v2")` | `TransformersEmbeddingModel` (cached locally) |
| `PointStruct` + `client.upsert` | `new Document(uuid, text, metadata)` + `movieVectorStore.add(...)` |
| `Filter(must=[FieldCondition(...)])` | `FilterExpressionBuilder` (`eq`, `gte`, `and`) |
| `client.query_points(...)` | `movieVectorStore.similaritySearch(SearchRequest)` |
| `groq_client.chat.completions.create(...)` | `chatClient.prompt().user(prompt).call().content()` |

---

## 5. Common Gotchas Checklist

1. **Port `6334` vs `6333`**: Qdrant REST/dashboard uses `6333`, but Spring AI's `QdrantClient` speaks **gRPC on `6334`**. Setting `6333` causes `UNIMPLEMENTED: HTTP status code 404`.
2. **`recreateCollectionAsync` bug (`client:1.18.0`)**: deletes unconditionally and crashes if the collection doesn't exist yet — use `if (!collectionExistsAsync) createCollectionAsync` instead.
3. **Case sensitivity**: Qdrant `Keyword` matching is exact — always `normalize(...)` on both ingest and query, and **re-run `/api/movies/ingest`** after changing metadata format.
4. **Double URL encoding**: `South%2520Korea` decodes to literal `"South%20Korea"` (0 matches). Use `South%20Korea` once in `curl`, or a plain space `South Korea` in Postman/Bruno/Insomnia.
5. **Default `topK=3`**: pass `topK=5` explicitly when asking for 5 movies.
6. **Re-ingest after metadata changes**: deterministic UUIDs mean calling `POST /api/movies/ingest` safely updates existing points in place with no duplicates.
7. **ONNX model cache**: `spring.ai.embedding.transformer.cache.directory=${user.home}/.cache/spring-ai-transformers` prevents re-downloading `model.onnx` (86 MB) from GitHub on every restart.
