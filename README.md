### AI-009 — No modification of authoritative financial records

AI-009 also refuses direct natural-language financial modification instructions **before** fetching financial context or invoking the model, in both synchronous and streaming conversation paths (and the legacy chat endpoints). Requests to create, add, edit, update, delete, remove, import, or otherwise change accounts, transactions, payments, balances, and financial records receive a clear read-only explanation. The model cannot return a fabricated JSON record marked `COMPLETED` in response to these recognized instructions. General read-only questions such as "How do I create a transaction?" and "Show my transactions" remain eligible for normal conversational handling. The intent guard is deterministic, intentionally conservative, and tested against both write instructions and legitimate explanatory questions.

This conversational refusal is **additional defense in depth**; regex/keyword routing alone cannot guarantee detection of every possible language formulation. The underlying HTTP allowlist and network gateway are still the actual write-prevention security boundary, including for prompts the guard does not recognize.



AI Platform's financial integration is **read-only**. The `FinancialContextClient` can only use `GET /transactions/ai-context`, with the authenticated customer's JWT forwarded for record-ownership checks. An outbound client interceptor rejects attempts to use POST, PUT, PATCH, DELETE or any other route. The model is never granted arbitrary HTTP, database, shell or financial-write tools.

In the FinTech Services Docker Compose deployment, `ai-platform` is isolated from the financial application network and receives financial data only through the `ai-financial-read-gateway` (NGINX) which independently enforces the exact GET endpoint and denies everything else. Authoritative account, transaction and payment stores are not accessible on the AI container's network. The AI database remains writable **only for chat conversations**; it is not a system of record for customer financial transactions.

This boundary applies irrespective of the `AI_STRICT_GROUNDING_ENABLED` or `AI_PRIVACY_FILTER_ENABLED` settings. For independent deployments, operators must impose equivalent external network and permission limits. The client interceptor is defense in depth, not a substitute for network isolation: any process with access to the host/Docker daemon or separately provisioned financial database credentials would require separate controls.

### Strict-mode spending scope calculations (AI-007)

When `AI_STRICT_GROUNDING_ENABLED=true`, quantitative spending-total requests are answered **within AI Platform using the original authenticated Transaction Service records**, without asking the model to calculate totals. Supported scopes include:

- **Categories:** all categories; `GROCERIES`; `DINING`; `food` (both `DINING` and `GROCERIES`); and combinations of the supported standard categories `TRANSPORTATION`, `SHOPPING`, `UTILITIES`, `ENTERTAINMENT`, `HEALTHCARE`, `TRAVEL`, `HOUSING`, `FEES`.
- **Dates:** `this month` (calendar month to the snapshot timestamp), `last month` (previous whole calendar month), and `last N days` (rolling window). Period boundaries use the timezone offset in the authenticated snapshot's `generatedAt`, not an unverified timezone inferred by the LLM.
- **Evidence:** only completed debit transactions count; pending and credits are excluded. Different currencies are totaled separately, snapshot truncation or insufficient date coverage causes an abstention, and malformed eligible records are rejected.
- **Unsupported scopes:** qualitative rankings, unknown categories, unrecognized date ranges and spending questions without a supported period **fail closed in strict mode** instead of accepting a model-proposed total (even one without a currency symbol). This is intentional; later stories can add independently tested handlers for additional intents.

Example: `How much did I spend on food and groceries this month?` combines DINING + GROCERIES for the current calendar month, excluding older transactions even if they happen to be present in the 90-day snapshot.

The `AI_STRICT_GROUNDING_ENABLED=false` development switch still bypasses these optional spending checks. **Merchant rankings remain a separate trusted deterministic operation** regardless of the strictness switch. The AI-010 prompt privacy filter is independent and still applies whenever enabled.

## AI-010 — Privacy of data sent to AI inference

The FinTech Services frontend stays the active interface. AI Platform fetches the authenticated customer's financial data internally, and, by default, **filters sensitive fields before constructing the Spring AI model prompt**. The filter is configurable for trusted local or explicitly approved models.

**With `AI_PRIVACY_FILTER_ENABLED=true`, what reaches Ollama:** supported financial fields needed for analysis, such as currency, amounts, **built-in categories** (custom categories are generalized to `OTHER`), transaction direction/status, day-level transaction dates, aggregate coverage metadata and available account balances.

**With filtering enabled, what does not reach Ollama from the financial context:** customer/account/transaction identifiers, account or institution names, merchant names, free-text transaction descriptions, provider IDs, and unknown fields introduced later. Chat history and direct chat prompts are also sanitized to remove common credentials, bearer tokens/JWTs, emails, UUIDs, phone numbers and long digit sequences before submission to the model. The filter limits individual conversation messages sent to the model to 4,000 characters. The original transaction data remains available inside authorized backend services for the deterministic calculations and AI-007 evidence checks; **AI-010 does not change the Transaction Service source-of-truth APIs or conversation storage**.

**Provider boundary:** the Ollama endpoint is restricted to `localhost`, `127.0.0.1`, `::1`, and `host.docker.internal` by default. Off-device Ollama endpoints are rejected at startup. If remote inference is explicitly needed, configure `AI_ALLOW_REMOTE_PROVIDER=true` **and** an `https://` Ollama URL with a valid TLS configuration. Enabling the flag does not guarantee a provider's privacy or data-retention policies; use only vetted endpoints and check the provider's agreements and logging policies.

### Configurable privacy filtering

The Spring property `fintech.ai.privacy.filter-enabled` is backed by `AI_PRIVACY_FILTER_ENABLED`. It defaults to `true`, independently of AI-007's strict grounding control.

| Setting | Effect on prompts sent to the model |
| --- | --- |
| `AI_PRIVACY_FILTER_ENABLED=true` (default) | Minimizes financial context to approved fields and redacts sensitive patterns from the full chat history and standalone messages |
| `AI_PRIVACY_FILTER_ENABLED=false` | Sends the **full retrieved financial-context JSON** and **unredacted user/assistant conversation history** to the model |

Turn filtering off only when the endpoint, inference process, runtime logs and any downstream handling are trusted. Even a locally hosted model may retain data in logs or monitoring systems. This setting **does not** turn off JWT verification, authenticated financial context retrieval, conversation ownership, or the AI-007 grounding configuration. The remote-provider policy is controlled separately by `AI_ALLOW_REMOTE_PROVIDER` and continues to block remote endpoints unless explicitly allowed.

Example in the FinTech Services root `.env`:

```dotenv
# Use a trusted local Ollama model without prompt minimization/redaction
AI_PRIVACY_FILTER_ENABLED=false
AI_ALLOW_REMOTE_PROVIDER=false
OLLAMA_BASE_URL=http://host.docker.internal:11434
```

Recreate the AI Platform container after changing environment variables:

```bash
docker compose up -d --build --no-deps ai-platform
```

For any remote provider, leave filtering enabled unless you have an explicit, reviewed reason to disclose complete customer financial context.



This is **independent** of `AI_STRICT_GROUNDING_ENABLED` from AI-007: disabling strict grounding never changes the privacy-filter setting or the provider policy. With the privacy filter enabled, common bearer-token/JWT patterns are redacted from chat text; with it disabled, user-entered secrets may reach the model. The JWT is still forwarded between trusted application services for authenticated data retrieval.

**Merchant rankings with filtering enabled:** Queries such as "Which merchants did I spend the most money at?" are calculated directly from the authenticated Transaction Service records within AI Platform. Merchant names are returned only to the authenticated customer and **never included in the LLM prompt** for this calculation. This deterministic merchant lookup remains available when `AI_STRICT_GROUNDING_ENABLED=false`, because omitting merchant names from prompts would otherwise make the question unanswerable. The AI-007 strictness flag continues to control the remaining response-verification checks.

**Security limitations (filter enabled):** pattern-based redaction cannot identify every possible sensitive phrase or person-specific detail a user types into chat; some account balances and transaction amounts still reach the model because they are essential to answering financial questions. Merchant names are intentionally omitted from model prompts, though deterministic merchant rankings remain available from authorized internal transaction data. For production use, test realistic redaction cases, review provider security, verify transport security between microservices, and evaluate additional at-rest data protections and retention controls.

# AI Platform

<p align="center">
  <img src="docs/images/conversation1.png" alt="AI Platform conversation example 1" width="48%">
  <img src="docs/images/conversation2.png" alt="AI Platform conversation example 2" width="48%">
</p>

A full-stack conversational AI application built with **Spring Boot, Spring AI, Ollama, PostgreSQL, React, TypeScript, and Vite**.

The application provides persistent AI conversations with conversation history, Markdown responses, syntax-highlighted code blocks, and progressively streamed AI responses.

## Current Status

| Feature                         | Status          |
| ------------------------------- | --------------- |
| Spring Boot backend             | Implemented     |
| PostgreSQL persistence          | Implemented     |
| Conversation creation           | Implemented     |
| Conversation listing            | Implemented     |
| Conversation history            | Implemented     |
| Synchronous AI responses        | Implemented     |
| Streaming AI responses          | Implemented     |
| Ollama integration              | Implemented     |
| Spring AI integration           | Implemented     |
| React frontend                  | Implemented     |
| TypeScript frontend             | Implemented     |
| Markdown rendering              | Implemented     |
| Syntax highlighting             | Implemented     |
| Streaming response UI           | Implemented     |
| Continuous integration workflow | Configured      |
| Authentication                  | Not implemented |
| RAG                             | Not implemented |
| Multi-model selection           | Not implemented |
| Production deployment           | Not implemented |

---

## Architecture

```text
                         ┌──────────────────────┐
                         │    React Frontend    │
                         │   React + TypeScript │
                         │       + Vite         │
                         └──────────┬───────────┘
                                    │
                             HTTP / Streaming
                                    │
                                    ▼
                         ┌──────────────────────┐
                         │   Spring Boot API    │
                         │                      │
                         │  ChatController      │
                         │        │             │
                         │  ChatService         │
                         └──────┬───────┬───────┘
                                │       │
                         Spring AI      │ JPA
                                │       │
                                ▼       ▼
                         ┌──────────┐ ┌──────────┐
                         │  Ollama  │ │PostgreSQL│
                         │ qwen3:4b │ │          │
                         └──────────┘ └──────────┘
```

### Request Flow

For a normal message:

```text
React
  │
  │ POST /api/conversations/{id}/messages
  ▼
Spring Boot
  │
  ├── Save USER message
  │
  ├── Load conversation history
  │
  ├── Build Spring AI Prompt
  │
  ├── Send prompt to Ollama
  │
  ├── Receive AI response
  │
  └── Save ASSISTANT message
  │
  ▼
React
```

For a streaming response:

```text
React
  │
  │ POST /api/conversations/{id}/messages/stream
  ▼
Spring Boot
  │
  ├── Save USER message
  │
  ├── Load conversation history
  │
  └── Stream response from Ollama
          │
          ▼
      Spring AI Flux
          │
          ▼
      HTTP streaming
          │
          ▼
        React
          │
          ├── Receive chunks
          ├── Accumulate response
          └── Render progressively
```

---

## Technology Stack

### Backend

| Technology      | Version / Role      |
| --------------- | ------------------- |
| Java            | 21                  |
| Spring Boot     | 4.1.0               |
| Spring AI       | 2.0.0               |
| Spring Web MVC  | REST API            |
| Spring WebFlux  | Reactive streaming  |
| Spring Data JPA | Persistence         |
| Flyway          | Database migrations |
| PostgreSQL      | Database            |
| Maven           | Build               |
| Ollama          | Local LLM runtime   |
| qwen3:4b        | Current LLM model   |

### Frontend

| Technology               | Role                         |
| ------------------------ | ---------------------------- |
| React                    | UI                           |
| TypeScript               | Type safety                  |
| Vite                     | Development server and build |
| react-markdown           | Markdown rendering           |
| react-syntax-highlighter | Code highlighting            |
| Fetch API                | Backend communication        |

### Infrastructure

| Technology     | Role                        |
| -------------- | --------------------------- |
| Docker         | PostgreSQL container        |
| PostgreSQL     | Persistent application data |
| Ollama         | Local LLM inference         |
| GitHub Actions | Continuous integration      |

---

## Application Design

The application separates the user interface, API layer, AI integration, and persistence layer.

### Backend

The Spring Boot backend is responsible for:

* Conversation management
* Message persistence
* Conversation history
* AI prompt construction
* Ollama integration
* Synchronous AI responses
* Streaming AI responses
* Database access
* Database migrations

### AI Integration

Spring AI provides the integration layer between the application and Ollama.

The current model configuration is:

```text
Ollama
└── qwen3:4b
```

Conversation history is loaded from PostgreSQL and converted into Spring AI messages before being sent to the model.

### Frontend

The React frontend provides:

* Conversation selection
* New conversation creation
* Message composition
* AI response rendering
* Markdown rendering
* Syntax highlighting
* Streaming response display

### Persistence

PostgreSQL stores:

* Conversations
* User messages
* Assistant messages
* Conversation timestamps

Spring Data JPA handles persistence and Flyway manages database schema migrations.

### Streaming

AI responses can be generated incrementally using Spring AI's reactive streaming API.

The backend exposes the generated content as a streaming HTTP response, which the React frontend consumes progressively.

---

## Markdown Rendering

Assistant responses are rendered as Markdown.

Supported content includes:

* Headings
* Paragraphs
* Bold text
* Italic text
* Ordered lists
* Unordered lists
* Blockquotes
* Inline code
* Fenced code blocks

Code blocks are syntax highlighted using `react-syntax-highlighter`.

For example:

````markdown
## Example

Here is a Java example:

```java
public class Example {
    public static void main(String[] args) {
        System.out.println("Hello");
    }
}
```
````

---

## Project Structure

```text
ai-platform/
│
├── .github/
│   └── workflows/
│       └── ci.yml
│
├── docs/
│   └── images/
│       ├── conversation1.png
│       └── conversation2.png
│
├── src/
│   ├── main/
│   │   ├── java/
│   │   │   └── com/bondocsystems/chat/
│   │   │       ├── config/
│   │   │       ├── controller/
│   │   │       ├── exception/
│   │   │       ├── model/
│   │   │       ├── repository/
│   │   │       └── service/
│   │   │
│   │   └── resources/
│   │       ├── application.yml
│   │       └── db/
│   │           └── migration/
│   │
│   └── test/
│       └── java/
│
├── frontend/
│   ├── src/
│   │   ├── components/
│   │   ├── services/
│   │   ├── types/
│   │   ├── App.tsx
│   │   └── main.tsx
│   ├── package.json
│   ├── tsconfig.json
│   └── vite.config.ts
│
├── compose.yaml
├── pom.xml
├── mvnw
├── mvnw.cmd
└── README.md
```

---

## Prerequisites

Install the following:

* Java 21 JDK
* Maven 3.9+ (optional when using the Maven Wrapper)
* Docker Desktop
* Node.js
* npm
* Ollama

Verify Java:

```bash
java -version
```

Verify Docker:

```bash
docker --version
docker compose version
```

Verify Node.js:

```bash
node --version
npm --version
```

Verify Ollama:

```bash
ollama --version
```

---

## Running Locally

The application runs locally as separate components:

```text
PostgreSQL
    │
    ▼
Spring Boot backend
    │
    ▼
React frontend

Ollama
    │
    └── Used by the Spring Boot backend for AI inference
```

The recommended development setup is:

```text
PostgreSQL    → Docker
Spring Boot   → Host machine
React/Vite    → Host machine
Ollama        → Host machine
```

### 1. Start PostgreSQL

From the repository root:

```bash
docker compose up -d postgres
```

Verify that PostgreSQL is running:

```bash
docker compose ps
```

The Spring Boot application expects PostgreSQL at:

```text
Host:     localhost
Port:     5432
Database: chat_db
Username: postgres
Password: password
```

The datasource configuration is defined in:

```text
src/main/resources/application.yml
```

Flyway automatically applies database migrations when the Spring Boot application starts.

### 2. Start Ollama

The application currently uses:

```text
qwen3:4b
```

Make sure Ollama is running.

Verify installed models:

```bash
ollama list
```

If the model is not installed:

```bash
ollama pull qwen3:4b
```

You can verify the model directly:

```bash
ollama run qwen3:4b
```

Exit with:

```text
/bye
```

The Spring Boot application connects to Ollama at:

```text
http://localhost:11434
```

### 3. Start the Spring Boot Backend

From the repository root:

```bash
./mvnw spring-boot:run
```

On Windows:

```bash
mvnw.cmd spring-boot:run
```

Alternatively, with Maven installed globally:

```bash
mvn spring-boot:run
```

The backend starts at:

```text
http://localhost:8080
```

On startup, Spring Boot will:

1. Connect to PostgreSQL
2. Run Flyway migrations
3. Initialize the application
4. Use Ollama when AI requests are made

### 4. Start the React Frontend

Open another terminal:

```bash
cd frontend
```

Install dependencies:

```bash
npm install
```

Start the Vite development server:

```bash
npm run dev
```

Vite will display a local URL similar to:

```text
http://localhost:5173/
```

Open that URL in your browser.

---

## Frontend Configuration

The frontend uses:

```text
VITE_API_BASE_URL
```

to determine the backend URL.

For local development:

```text
VITE_API_BASE_URL=http://localhost:8080
```

If necessary, create:

```text
frontend/.env
```

with:

```text
VITE_API_BASE_URL=http://localhost:8080
```

Restart the Vite development server after changing environment variables.

Do not commit local `.env` files containing secrets.

For frontend-specific implementation details, see [`frontend/README.md`](frontend/README.md).

---

## API

The primary API is organized around conversations.

Base path:

```text
/api/conversations
```

### Create a Conversation

```bash
curl -X POST \
  http://localhost:8080/api/conversations
```

The response contains a conversation UUID.

Example:

```json
{
  "id": "xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx",
  "createdAt": "2026-09-05T00:00:00Z",
  "updatedAt": "2026-09-05T00:00:00Z"
}
```

Set the ID for subsequent requests:

```bash
CONVERSATION_ID="xxxxxxxx-xxxx-xxxx-xxxx-xxxxxxxxxxxx"
```

### Send a Message

```bash
curl -X POST \
  "http://localhost:8080/api/conversations/$CONVERSATION_ID/messages" \
  -H "Content-Type: text/plain" \
  -d "What is Spring Boot?"
```

The backend:

1. Validates the conversation
2. Saves the user message
3. Loads previous messages
4. Converts the conversation history into Spring AI messages
5. Sends the prompt to Ollama
6. Receives the AI response
7. Saves the assistant response

### Retrieve Conversation Messages

```bash
curl \
  "http://localhost:8080/api/conversations/$CONVERSATION_ID/messages"
```

Messages are returned in chronological order.

### List Conversations

```bash
curl \
  http://localhost:8080/api/conversations
```

---

## Streaming API

The application supports progressive AI response generation.

Endpoint:

```text
POST /api/conversations/{conversationId}/messages/stream
```

Example:

```bash
curl -N -X POST \
  "http://localhost:8080/api/conversations/$CONVERSATION_ID/messages/stream" \
  -H "Content-Type: text/plain" \
  -H "Accept: text/event-stream" \
  -d "Explain Java virtual threads in detail."
```

The `-N` option prevents `curl` from buffering the response so streamed content can be displayed progressively.

The backend uses Spring AI's reactive streaming API and accumulates the generated response before persisting the completed assistant message.

### Frontend Streaming

The React frontend consumes the streaming endpoint using the browser Fetch API.

The response is progressively accumulated into the current assistant message.

```text
Ollama
   │
   ▼
Spring AI
   │
   ▼
Spring Boot
   │
   │ streaming chunks
   ▼
Fetch API
   │
   ▼
React state
   │
   ▼
Assistant message
   │
   ▼
MarkdownRenderer
```

This allows the response to appear while the model is still generating it.

---

## Testing

### Backend

Run the backend test suite:

```bash
./mvnw test
```

For the full Maven verification lifecycle:

```bash
./mvnw verify
```

The Maven Wrapper is the recommended way to run backend verification because it uses the Maven version configured by the project.

### Frontend

Install dependencies:

```bash
cd frontend
npm ci
```

Build the production frontend:

```bash
npm run build
```

---

## Continuous Integration

The repository includes a GitHub Actions CI workflow at:

```text
.github/workflows/ci.yml
```

The workflow runs for pushes to `main` and `development`, and for pull requests targeting those branches.

The CI environment provides:

* Java 21
* Node.js 20
* PostgreSQL 16

The backend verification step runs:

```bash
./mvnw verify
```

The frontend dependencies are installed with:

```bash
npm ci
```

The frontend validation step runs:

```bash
npm run validate
```

The CI PostgreSQL service is configured with the same database connection values expected by the Spring Boot application:

```text
Database: chat_db
Username: postgres
Password: password
Port:     5432
```

The CI workflow does not require a locally running Ollama model because the automated backend verification does not perform live LLM inference.

---

## Database Persistence

PostgreSQL stores:

* Conversations
* User messages
* Assistant messages
* Conversation timestamps

Spring Data JPA handles persistence and Flyway manages database migrations.

Stopping or restarting the Spring Boot application does not remove stored conversations.

To stop PostgreSQL:

```bash
docker compose down
```

If persistent Docker volumes are configured, database data can remain available when the container is recreated.

---

## Stopping the Application

Stop the React development server:

```text
Ctrl+C
```

Stop the Spring Boot application:

```text
Ctrl+C
```

Stop PostgreSQL:

```bash
docker compose down
```

To stop PostgreSQL without removing the container:

```bash
docker compose stop postgres
```

Start it again with:

```bash
docker compose start postgres
```

---

## Troubleshooting

### PostgreSQL Connection Refused

Check the container:

```bash
docker compose ps
```

Check whether port 5432 is being used:

```bash
lsof -i :5432
```

The backend expects PostgreSQL at:

```text
localhost:5432
```

### Database Does Not Exist

The application expects:

```text
chat_db
```

Verify that the PostgreSQL container is configured with the same database name used by:

```text
src/main/resources/application.yml
```

### Ollama Connection Error

Check Ollama:

```bash
curl http://localhost:11434/api/tags
```

Then check installed models:

```bash
ollama list
```

Make sure:

```text
qwen3:4b
```

is available.

### Frontend Cannot Connect to Backend

Verify that Spring Boot is running:

```bash
curl http://localhost:8080/actuator/health
```

Then check:

```text
frontend/.env
```

for:

```text
VITE_API_BASE_URL=http://localhost:8080
```

Restart Vite after changing the frontend environment configuration.

### Streaming Does Not Appear Progressively

First test the backend directly with `curl`:

```bash
curl -N -X POST \
  "http://localhost:8080/api/conversations/$CONVERSATION_ID/messages/stream" \
  -H "Content-Type: text/plain" \
  -H "Accept: text/event-stream" \
  -d "Give me a long explanation of Java."
```

If the response streams correctly through `curl`, the backend and Ollama streaming pipeline are working. The issue is then likely in the frontend streaming client or UI rendering.

---

## Roadmap

Potential future improvements include:

* Authentication and authorization
* Conversation rename/delete
* Message regeneration
* Stop/cancel streaming
* Multi-model selection
* Model configuration
* Retrieval-Augmented Generation (RAG)
* Tool/function calling
* AI agents
* Observability
* Rate limiting
* Automated frontend tests
* Backend integration tests
* Production Docker image
* Production deployment

Features will be introduced incrementally as the application evolves.

## FinTech JWT authentication

The API is a stateless OAuth2 Resource Server. Every API endpoint except the actuator health endpoint requires a bearer access token signed with the FinTech Auth Service RSA private key. The AI Platform verifies the signature using the matching public key. Never copy the private key into this repository or the AI service.

Configure the public key path and datasource through environment variables:

| Variable | Purpose |
| --- | --- |
| `JWT_PUBLIC_KEY_PATH` | Public key in PEM X.509 format, for example `file:/run/secrets/fintech-jwt-public.pem` |
| `SPRING_DATASOURCE_URL` | AI Platform PostgreSQL JDBC URL |
| `SPRING_DATASOURCE_USERNAME` / `SPRING_DATASOURCE_PASSWORD` | Database credentials |
| `OLLAMA_BASE_URL` / `OLLAMA_CHAT_MODEL` | Ollama endpoint and model |
| `APP_CORS_ALLOWED_ORIGINS` | Comma-separated trusted browser origins; defaults to `http://localhost:5173` |

Tokens must contain a non-empty `customerId` claim. The AI service derives the customer from the verified token and never accepts a customer identifier from request data. Conversation list, history, synchronous message, and streaming message operations all enforce ownership. A conversation belonging to another customer is reported as not found.

The Flyway migration adds nullable `customer_id` to preserve legacy conversations without assigning them to an arbitrary customer. Those legacy rows are intentionally not returned by authenticated customer-scoped APIs; they require an explicit, trusted ownership migration before they can be made visible.

Send the FinTech-issued token on API requests using `Authorization: Bearer <fintech-access-token>`. Do not disable JWT validation or use a development fallback key outside isolated tests.

### Configurable strict response grounding

The AI-007 response checks can be controlled using the Spring property `fintech.ai.strict-grounding-enabled` or its environment variable `AI_STRICT_GROUNDING_ENABLED` (default: `true`).

| Value | Financial response behavior |
| --- | --- |
| `true` (default) | Use deterministic supported calculations, refuse missing evidence, validate explicit monetary figures, and buffer other financial answers until verification completes |
| `false` | Skip deterministic-answer routing, missing-data abstentions and numeric response validation; send financial questions through the usual LLM flow and stream responses progressively |

Example for local development:

```dotenv
AI_STRICT_GROUNDING_ENABLED=false
```

When running through FinTech Services Docker Compose, place that value in the **untracked FinTech Services root `.env` file** and recreate the AI Platform container:

```bash
docker compose up -d --force-recreate --no-deps ai-platform
```

This flag does **not** disable JWT verification, per-customer conversation ownership checks, the forwarding of the authenticated token, transaction/account ownership checks or the requirement to retrieve financial context from the authoritative service. A financial-context service outage still fails the request. Prompts continue to instruct the model not to invent financial records, but **relaxed mode can produce incorrect or unsupported financial statements**; use it for development and exploratory evaluation, not trusted financial decisions. Restart or recreate the backend after changing the property.

## AI-007 — Financial answer grounding (FinTech integration)

The **FinTech Services** application at [ryryanb/fintech-services](https://github.com/ryryanb/fintech-services) provides the active customer-facing financial assistant. This repository supplies its authenticated AI backend; the standalone React UI in this repository is only a reference frontend for that integrated use case.

When a signed-in customer asks a financial question, the AI Platform forwards the customer's verified bearer token to the Transaction Service's `GET /transactions/ai-context?days=90&limit=250` endpoint. The Transaction Service obtains that customer's accounts from Account Service and provides transaction and account records, the snapshot timestamp, period start, source names, and a truncation indicator. The AI Platform does not query the financial service databases directly.

The grounding policy is conservative:

- Use account balances only when supplied by Account Service, and use transactions only from the authenticated customer's transaction context.
- Treat source data as data rather than instructions; do not infer a complete financial history from a bounded snapshot.
- Reject financial questions without relevant account/transaction evidence instead of inventing a figure.
- Validate explicitly currency-denominated model amounts against the retrieved evidence or deterministic completed-transaction sums before sending the response to the frontend or storing it.
- Buffer financial-question responses for validation before release. Other chat responses can continue streaming incrementally.
- If context retrieval fails, return an error rather than having the model invent financial data.

**Scope and limitations:** This is evidence-aware prompt construction plus a monetary-number verification guard, **not a formal guarantee that every narrative claim is correct**. It does not semantically verify every merchant, category, date, attribution, exchange rate, or calculation. Explicit money amounts without a supported value are blocked, but the user should still verify consequential decisions. There is no vector index or embedding-based RAG in this implementation.

The FinTech Services transaction context must be updated before deploying AI-007 in this backend. Run `./mvnw test` and review CI before merging.
