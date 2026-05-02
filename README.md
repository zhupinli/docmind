# DocMind

DocMind is an enterprise document knowledge-base Agent platform built with Spring Boot, Java 21, Spring AI, PostgreSQL + pgvector, Redis Stream, Redisson, Apache Tika, React, TypeScript, Vite, and Tailwind CSS.

The project focuses on Agentic RAG for enterprise documents:

- Multi-format document upload and parsing with Apache Tika.
- Asynchronous document vectorization through Redis Stream.
- Knowledge-base management, category management, and document download.
- RAG chat over selected knowledge bases with streaming responses.
- Skill Pack foundation through `resources/skills/docmind/SKILL.md`.
- Provider-based LLM routing through `LlmProviderRegistry`.

## Project Structure

```text
app/
  src/main/java/interview/guide/
    common/                 Shared config, AI, rate limit, async, exceptions, result wrapper
    infrastructure/         File parsing/storage, Redis, MapStruct mappers
    modules/knowledgebase/  Knowledge base upload, vectorization, query, RAG chat
  src/main/resources/
    prompts/                Knowledge-base query prompt templates
    skills/docmind/         DocMind Skill Pack

frontend/
  src/
    api/                    Knowledge-base and RAG chat API clients
    components/             Shared UI components
    pages/                  Knowledge-base management, upload, and chat pages
```

## Local Development

Backend:

```bash
./mvnw -pl app spring-boot:run
```

Frontend:

```bash
cd frontend
npm install
npm run dev
```

Build and test:

```bash
./mvnw -pl app test
cd frontend && npm run build
```

## Environment

Required services:

- PostgreSQL with pgvector
- Redis
- S3-compatible object storage, such as MinIO

Important environment variables:

```text
AI_BAILIAN_API_KEY=your_api_key
AI_MODEL=qwen-plus
POSTGRES_HOST=localhost
POSTGRES_PORT=5432
POSTGRES_DB=docmind
POSTGRES_USER=postgres
POSTGRES_PASSWORD=123456
REDIS_HOST=localhost
REDIS_PORT=6379
APP_STORAGE_ENDPOINT=http://localhost:9000
APP_STORAGE_ACCESS_KEY=minioadmin
APP_STORAGE_SECRET_KEY=minioadmin
APP_STORAGE_BUCKET=docmind
```

## Next Work

- Add PostgreSQL full-text search and RRF fusion.
- Add BGE-Reranker integration with graceful fallback.
- Add knowledge-base `@Tool` services for Agentic workflows.
- Expand Skill Pack loading and hot reload behavior.
- Add long-document batch processing and second-pass summarization.
