# AI Usage Log

## Development assistance

ChatGPT/Codex assisted with requirement planning, design explanations, implementation and test reference code,
debugging, code review, documentation and deployment configuration. The developer integrated the changes and ran
validation in incremental checkpoints. This is a summary of material assistance, not a full prompt transcript.

## Runtime AI

`POST /api/support/ask` uses Groq with the configurable model `openai/gpt-oss-20b` to select one tool:

- `get_order_status`: answer “Where is my order?”
- `explain_order_delay`: answer “Why is it late?”
- `unsupported_question`: reject unrelated questions.

The backend checks customer ownership, validates the tool call and reads current order data to construct the
answer. The model does not determine order status or modify payments and assignments. Delay reasons are classified
by backend rules and returned/logged for operations. Without a stored delivery promise, lateness is reported as
`UNKNOWN`.

## Validation and configuration

Automated support tests use a simulated provider. Both supported questions were tested locally with the real
Groq API through Swagger. Deployed end-to-end and load verification remain incomplete; current limitations are
recorded in [README.md](README.md).

Private credentials are supplied through environment settings and are not included in this log.
