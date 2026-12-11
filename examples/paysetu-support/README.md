# PaySetu Support: an example app that uses Prahari AI

PaySetu is a **fictional** UPI payments app. This folder is its customer-support chatbot. It shows how a real product team would put Prahari between its app and the LLM, and what changes for its customers: nothing visible.

```
Customer's browser ──> PaySetu server (/api/chat, holds the API key) ──> Prahari gateway ──> Gemini / Groq / simulated
```

- **The customer** chats normally. They never see Prahari.
- **PaySetu's server** (`server/chat.ts`) uses the standard `openai` SDK. The integration is one line: `baseURL` points at Prahari.
- **Prahari** masks Aadhaar, PAN and other Indian PII before the LLM sees it, answers repeated questions from its cache, refuses to reuse answers when details differ (₹500 vs ₹5,000), fails over between providers and enforces the key's budget.
- The **"What Prahari did"** panel reads Prahari's `x-prahari-*` response headers and explains each answer in plain words: a one-line outcome, the four pipeline stages (mask, cache, AI, restore), time and cost, and a link to the request in the Prahari dashboard. Each answer in the chat carries a `#n` chip that opens its card. Two tabs keep long chats tidy: **This answer** (one card, with Older / Newer) and **All answers** (one line per answer). The panel covers the open chat only.

## Run it locally

You need the Prahari backend running (see the main README) and a Prahari API key.

1. Open the Prahari dashboard at http://localhost:5173/app/keys and create a key named `paysetu-bot` with the `default` policy. Copy the `pk_live_...` value.
2. Configure the chatbot:
   ```bash
   cd examples/paysetu-support
   cp .env.example .env.local
   # paste the key into PRAHARI_API_KEY in .env.local
   npm install
   npm run dev
   ```
3. Open http://localhost:5174 and click the suggested questions.

| Try this | What Prahari does |
|---|---|
| "How do I reset my UPI PIN?", then **New chat** and ask again | First: sent to the AI. Second: answered from cache in about 20 ms at ₹0. |
| "What are the steps to reset my UPI PIN?" | Different words, same meaning: served from the semantic cache. |
| The Aadhaar and PAN question | Both masked before the AI call; the reply shows the real values again. |
| The ₹500 question, then the ₹5,000 question in a new chat | Similarity is above 0.99, but the entity guard refuses to reuse the ₹500 answer. |

The cache works across customers on the **first message** of a conversation, which is where most repeated support questions are. Follow-up messages carry the conversation history, so they are only reused for an identical conversation.

The open chat is kept in the browser's `sessionStorage` (`src/chatStorage.ts`), so it survives a page refresh. The browser clears it when the tab closes, and **New chat** clears the conversation and the panel. The chat it replaces goes to the **Chats** sidebar on the left (a drawer on smaller screens), which keeps the last 10 chats of the tab (also in `sessionStorage`); opening one brings back its panel too. Each chat has a delete button, **Clear all** removes them all, and the sidebar also holds the light/dark theme toggle. The demo questions shown during a conversation open a new chat, because Prahari caches whole conversations and a repeat only matches without the earlier turns. It is never kept in `localStorage` or on a server, because the transcript holds the customer's restored personal details.

## Deploy (Vercel, free)

1. Import the repository in Vercel as a new project and set **Root Directory** to `examples/paysetu-support`.
2. Add environment variables (they stay on the server):
   - `PRAHARI_BASE_URL`: your Prahari URL plus `/v1`
   - `PRAHARI_API_KEY`: a key with a small daily budget
   - `PRAHARI_MODEL`: `prahari/smart`
   - `PRAHARI_DASHBOARD_URL`: your Prahari dashboard URL (optional)
3. Deploy. `api/chat.ts` becomes a Vercel Function.

Abuse protection has three layers:

- **Per visitor** (`server/visitorLimit.ts`): 8 messages a minute and 60 a day per IP address, counted in the function's memory. Vercel reuses warm instances, so this stops one busy client; it is not a global guarantee. For a hard per-IP limit, add a Vercel Firewall rate-limit rule on `/api/chat`.
- **Per call** (`shared/history.ts`): at most 20 messages and 12,000 characters of conversation go to the AI, so one call has a bounded cost.
- **Per key** (Prahari): the key's per-minute rate limit and its ₹ daily budget cap what the public chatbot can spend in total.

## Code map

| File | Purpose |
|---|---|
| `server/chat.ts` | Validates the conversation, calls Prahari with the OpenAI SDK, turns headers into `GatewayMeta`, maps errors to customer-friendly text |
| `api/chat.ts` | Vercel Function wrapper |
| `vite.config.ts` | Serves the same handler at `/api/chat` during `npm run dev` |
| `server/visitorLimit.ts` | Per-visitor message limit |
| `shared/history.ts` | Trims the conversation sent to the AI (20 messages, 12,000 characters) |
| `src/App.tsx` | Chat UI |
| `src/ChatSidebar.tsx` | **Chats** sidebar: New chat, past chats, delete, Clear all, theme toggle |
| `src/chatStorage.ts` | Open chat and past chats in `sessionStorage` |
| `src/Inspector.tsx`, `src/describe.ts` | "What Prahari did" panel, including **Sent to AI**: the customer's message exactly as the AI received it (from `x-prahari-redacted-prompt`, requested with `x-prahari-show-redacted: true`) |
| `src/__tests__/` | Handler tests with a mocked Prahari, UI tests |
