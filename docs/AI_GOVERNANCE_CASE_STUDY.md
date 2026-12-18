# EDITION AI Governance Case Study

Scope: implementation-level review of the AI editorial-assistant controls in this repository. This is a technical case study, not a privacy/legal assessment, model validation, security certification or production-readiness claim.

## 1. System purpose

EDITION is a multi-brand editorial publishing prototype for THE EDIT (`edit`) and FORM (`form`). Its AI capability is an optional assistant for headline directions, summaries, tags, SEO descriptions, image-alt-text suggestions and related internal-story candidates. A separate streaming action returns a short writing note.

The AI service is a FastAPI sidecar. It has no CMS write or publishing integration. The default provider is deterministic demo mode; an optional OpenAI adapter is available only when operator configuration and request-level controls permit external processing. The relevant design decision is recorded in ADR 0003 — AI is an editorial assistant, never a publisher (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docs/decisions/0003-human-approved-ai.md).

## 2. Data flow and trust boundaries

```text
Editorial draft + selected brand
             |
             v
Authenticated Next.js assistant route
  - same-origin check
  - rate limit
  - request schema and size bounds
  - provider / operator / role / consent gates
             |
             v
Approved-source candidate retrieval
  - fixed, checked-in corpus
  - same-brand filtering
  - keyword retrieval by default
  - optional consent-gated embeddings
             |
             v
Optional generation
  - deterministic local demo, OR
  - OpenAI structured package / free-text stream
             |
             v
Validation and source resolution
  - Pydantic package schema
  - related IDs allow-listed against retrieved sources
  - trusted title and slug restored from corpus metadata
             |
             v
AIWorkbench displays labelled suggestions
  - user chooses whether to apply a suggestion
  - no automatic CMS save or publish
             |
             v
Separate CMS editorial workflow
  - author may save / submit for review
  - editor or admin may publish
```

### 2.1 Approved corpus and retrieval

The runtime first loads `services/ai/app/corpus.json` (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/corpus.json). It contains a small, checked-in set of five editorial examples with stable IDs, slugs, brand labels, titles and excerpts. The Docker image also copies `src/data/articles.json` to `/app/content/articles.json` as a fallback corpus path if the primary file is absent.

The current retriever in `services/ai/app/main.py` (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py) filters candidates to the request's brand and ranks them using token overlap (intersection divided by union). The default retrieval path is keyword-based. When OpenAI mode, operator enablement, editor/admin authorization, per-request consent and an API key are all present, the service may use OpenAI embeddings to rank the same-brand corpus; embedding failures fall back to keyword retrieval.

Meaning of “approved”: corpus membership is trusted because the records are checked into the repository and supplied as the service's internal corpus. There is no runtime approval-status field, live CMS ingestion pipeline, permission-aware index or editorial corpus-management workflow. The current five-record corpus is a demonstration trust set, not a production content index.

### 2.2 Optional generation

- Demo mode: returns deterministic suggestions derived from the submitted title, deck and brand. It does not call an LLM or embedding provider, even when an API key happens to be configured.
- OpenAI package mode: sends the selected brief and retrieved source context to the configured OpenAI chat-completions endpoint. The brief is bounded in the request model; the generation prompt receives at most the first 6,000 characters of the draft body.
- Streaming writing note: `/api/assistant/stream` and `/v1/editorial/stream` are a distinct free-text path. The provider-backed stream is consent-gated, but it does not run corpus retrieval, related-source resolution or the structured `EditorialPackage` schema. Treat it as an unverified writing note, not as a cited or schema-validated story package.

## 3. Risk-and-control matrix

| Risk | Existing control | Implementation location | Test evidence | Remaining limitation |
|---|---|---|---|---|
| Draft data sent externally without authorization | Before sending a request to the internal AI sidecar, the web proxy requires provider mode, operator opt-in, an authenticated editor/admin session and explicit per-request consent. The sidecar then requires provider mode, operator enablement, an API key, request consent and configured bearer-token authentication. | Web package route (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/assistant/route.ts); web stream route (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/assistant/stream/route.ts); shared policy (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/lib/ai-processing-policy.ts); AI service gate (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py); workbench checkbox (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/components/AIWorkbench.tsx) | AI service consent tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py); role/operator/consent policy tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/tests/unit/ai-processing-policy.test.ts) | Checkbox consent is transient request input, not a durable consent receipt. It does not record the approver, policy version, purpose, provider terms or retention decision. |
| Cross-brand leakage in recommendations | Retrieval filters corpus candidates to the requested brand before ranking. | Retriever (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py); seed corpus (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/corpus.json) | `test_retrieval_stays_within_publication` in AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py) | Brand filtering is tested on a small fixed corpus. It does not establish retrieval quality or prevent unsupported facts in generated prose. |
| Model fabricates an internal source or changes its destination | Related-source proposals are accepted only when the proposed ID matches one of the retrieved candidates. The service replaces proposed title and slug with trusted corpus metadata and clamps relevance to [0, 1]. | `approved_related_sources` in AI service (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py) | `test_model_cannot_forge_internal_source_titles_or_slugs` in AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py) | This verifies internal IDs and metadata, not the truth of the model's explanation, factual claims, or relevance judgement. It does not verify arbitrary prose in the summary or writing-note stream. |
| Malformed or unbounded structured output | Pydantic constrains request lengths and validates the structured package: suggestion counts, summary, tag count, SEO description, alt text, related-source shape and relevance range. The FastAPI package endpoint declares the validated response model. | `EditorialRequest`, `EditorialPackage`, `SourceAttribution`, `openai_package` and `/v1/editorial/package` in AI service (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py) | `test_request_validation_rejects_unknown_brand`, `test_editorial_api_rejects_oversized_payload` and package contract tests in AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py) | The Next.js proxy maps fields from a successful service response but does not independently Zod-validate that response. The unstructured stream has no equivalent package schema. |
| AI autonomously publishes or changes a story | AI service has no publish endpoint or CMS write capability. The workbench holds results in client state; applying a suggestion is a separate user action. CMS publishing is role-gated to EDITOR/ADMIN. | AI service (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py); workbench (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/components/AIWorkbench.tsx); role policy (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/lib/auth.ts); publish route (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/cms/articles/%5Bid%5D/publish/route.ts); article update route (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/cms/articles/%5Bid%5D/route.ts) | `test_demo_output_requires_human_approval` in AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py); `authors can save drafts but cannot publish them` in CMS E2E tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/tests/e2e/publications.spec.ts) | The role boundary prevents author/AI publication, but it is not a two-person approval or an auditable AI-output sign-off. An editor/admin can publish directly; the CMS does not require a prior REVIEW state. |
| Direct unauthenticated access to AI service | Internal bearer token is checked when configured; production refuses protected AI requests when the token is missing. Docker Compose does not publish the AI service port to the host. | `verify_service_token` in AI service (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py); Compose service boundary (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/docker-compose.yml); AI service documentation (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/README.md) | `test_editorial_api_requires_internal_service_token` in AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py) | Network isolation and secret rotation still depend on deployment configuration. A bearer token is not a substitute for broader service identity, network and secret-management review. |
| Provider/service outage or misleading fallback | Demo mode has deterministic local output. In the AI service, embedding failure falls back to keyword retrieval. With `AI_PROVIDER=openai`, the package proxy returns an error rather than silently substituting demo output. | Web package route (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/assistant/route.ts); `retrieve_with_embeddings` and `demo_package` in AI service (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py) | `test_demo_mode_never_uses_embeddings_even_when_key_exists`; deterministic checks in evaluation harness (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/evaluate.py) | Contract tests do not evaluate external-provider availability, editorial quality, factuality, fairness or prompt-injection resistance. |

## 4. External-processing consent

The browser checkbox in `AIWorkbench.tsx` (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/components/AIWorkbench.tsx) starts unchecked. It sends `allowExternalProcessing` as a request field; it is not a browser-only preference that can bypass server policy.

For provider-backed package and stream requests, the web proxy now requires all of the following before making the internal AI-service request:

1. An authenticated EDITOR or ADMIN session.
2. `AI_PROVIDER=openai`.
3. `AI_EXTERNAL_PROCESSING_ENABLED=true` set by the operator.
4. The editor explicitly checks the consent box for that request.

The FastAPI sidecar then independently checks provider mode, operator enablement, `OPENAI_API_KEY` and request consent before calling embeddings or generation. In production, the service bearer-token dependency also requires the internal credential. Direct service requests without consent are rejected with HTTP 403.

The web proxy fails closed when one of its gates is absent: operator disablement returns HTTP 503, an AUTHOR role returns HTTP 403, and missing per-request consent returns HTTP 400. A missing API key is rejected at the sidecar before external provider processing.

When `AI_PROVIDER=demo` (the default), the system returns deterministic local suggestions and makes no external model/embedding request; the consent checkbox does not turn demo mode into provider mode. If the OpenAI provider is configured but unavailable, the structured package path returns an error rather than silently relabelling a demo response as model output.

Privacy limitation: the consent value is a per-request boolean, not a durable record. There is no stored consent event, named approver, timestamp, data-category inventory, retention receipt or policy-version record. The checkbox also relies on the user to confirm that the draft is cleared for external processing. This is a practical prototype gate, not a complete organizational consent-management process.

## 5. Source verification, schema validation and fallback

### Source verification

The OpenAI package prompt receives only the top retrieved same-brand candidates. When the model proposes related items, `approved_related_sources`:

- drops any candidate whose `source_id` is not in the retrieved candidate set;
- restores `slug` and `title` from trusted corpus data rather than accepting model-provided values;
- clamps numeric relevance into the [0, 1] range; and
- bounds the free-text reason.

This prevents a model from inventing an internal article identifier or changing the link destination for a verified related item. It does not independently fact-check the explanation or the rest of the generated package.

### Schema validation

The structured package uses Pydantic models. They constrain the request's title, deck, body, brand and image description; and constrain headline count, summary length, tag count, SEO-description length, alt-text length, related-source count and relevance values. The service forcibly sets `requires_human_approval=true` and validates the final provider JSON with `EditorialPackage.model_validate` before returning it. Invalid model output produces a provider error instead of being accepted as a package.

The streaming writing note is intentionally different: it is plain text and has no structured schema or source-ID verification. The UI labels the path separately.

### Deterministic fallback

The default demo provider produces clearly labelled deterministic suggestions. When the web proxy is in demo mode and its configured sidecar is unavailable, it can return a local deterministic package. If embeddings fail inside the AI service, keyword retrieval is used instead. Provider-backed package failures do not silently fall back to demo output, preserving the distinction between model-generated and illustrative suggestions.

The deterministic evaluator (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/evaluate.py) checks five contract conditions over three fixed briefs (15 checks). Its output is a regression check, not a factuality, quality or fairness score.

## 6. What the human approval boundary prevents

The assistant service cannot call CMS save, schedule or publish operations. Its package is held in workbench state; a person must choose whether to copy a headline or apply the summary, tags or alt-text suggestion to the current editor form. Saving the story is a separate CMS request.

The CMS then applies an independent role boundary: authors can create and edit their own unpublished drafts but cannot publish through either the dedicated publish endpoint or a status update; EDITOR and ADMIN roles can publish. The E2E test exercises the author-denial behavior.

This prevents the model or an author session from autonomously putting an AI-assisted story into the public publication feed. It does not establish a formal approval record, independent second-person review, or proof that each AI suggestion was checked. There is no dedicated AI-output approval entity or audit trail. An editor/admin can publish directly without a mandatory transition through REVIEW. The UI's `requiresHumanApproval` flag and copy are workflow signals, not a cryptographic or immutable sign-off.

## 7. Implemented controls versus recommendations

### Implemented in this branch

- Authenticated, same-origin, rate-limited web proxy routes for assistant requests.
- Provider and operator gates, explicit per-request consent, and editor/admin role authorization before external requests.
- An internal bearer-token boundary for the FastAPI endpoints, required by production configuration.
- Brand-scoped retrieval from a small checked-in corpus; optional embeddings are behind the external-processing gates.
- Structured Pydantic validation and related-source ID/metadata resolution for the package endpoint.
- Deterministic demo suggestions and keyword-retrieval fallback.
- A separate AI service with no publishing integration, plus manual suggestion application and role-gated CMS publishing.
- Regression tests for consent conditions, source-ID spoofing, brand filtering, service authentication, package constraints and the web role policy.

### Recommendations / future work (not implemented)

1. Persist a minimal consent record for each provider-backed request: user, role, timestamp, purpose, provider/model, policy version and consent decision. Do not store draft text in the consent record.
2. Add independent response-schema validation in the Next.js proxy so the browser-facing contract is defended even if the sidecar changes or returns an unexpected payload.
3. Add a formal approval transition if policy requires one: explicit reviewer identity, timestamp, reviewed-output version/hash and a requirement that publishing follows the approved state. Consider separation of duties for higher-risk content.
4. Add editorial quality and risk evaluations for factual fidelity, citation accuracy, prompt injection, sensitive-data handling, brand consistency, alt-text grounding and fairness. Human review should remain part of release evaluation.
5. Expand the corpus only through a governed editorial process with source ownership, freshness, publication permissions and removal handling. Evaluate retrieval relevance before replacing the current lexical seed.
6. Define retention, data-processing terms, provider logging controls, incident response and access review before enabling external processing in a real editorial operation.

## 8. Reproduction and evidence

Run the AI contract suite and deterministic evaluator:

```bash
cd services/ai
python -m pip install -r requirements.txt
pytest -q
python evaluate.py
```

Run the new web-policy unit test and the existing web unit suite from the repository root:

```bash
npm ci
npm test -- --run tests/unit/ai-processing-policy.test.ts
npm test
```

The relevant CMS permission E2E test is part of `tests/e2e/publications.spec.ts`; running the full browser suite also requires the isolated PostgreSQL/browser setup documented in the root README.

### Primary implementation and test references

- AI service and request/output models (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/main.py)
- Static editorial source corpus (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/app/corpus.json)
- AI package proxy (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/assistant/route.ts)
- AI streaming proxy (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/app/api/assistant/stream/route.ts)
- AI workbench and consent control (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/components/AIWorkbench.tsx)
- External-processing policy (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/src/lib/ai-processing-policy.ts)
- AI contract tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/tests/test_contract.py)
- New web-policy tests (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/tests/unit/ai-processing-policy.test.ts)
- CMS author/publisher E2E evidence (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/tests/e2e/publications.spec.ts)
- AI contract evaluation (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/evaluate.py)
- AI evaluation protocol and manual rubric (Link: https://github.com/sharanyasharma8/edition-editorial-platform/blob/main/services/ai/EVALUATION_PROTOCOL.md)

The project is a portfolio prototype. These controls make important boundaries inspectable and testable, but they do not establish production readiness or complete AI governance.
