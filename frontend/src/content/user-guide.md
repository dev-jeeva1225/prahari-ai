# Prahari AI user guide

This guide takes you through Prahari AI from the first visit to daily use. It covers every screen, every setting and every message you can meet. No earlier knowledge of AI gateways is needed.

Each task has the same parts: what it is for, the steps, and what you should see. Two labels tell you where you can do it:

> **Try it live** Works on the public site right now. No account needed.

> **Admin** Needs an admin account, which you have when you run your own Prahari. The public site has no sign-up. [Set up your own Prahari](#set-up-your-own-prahari) shows how to get one.

All names, numbers and IDs in this guide are made up. Use made-up data when you try the public site too.

## What Prahari does

Prahari AI is a gateway. It sits between your app and the AI company that answers your app's questions, such as Groq or Google Gemini. Your app sends each question to Prahari. Prahari checks it, protects it, uses a stored answer when that is safe, asks the AI when it is not, and records what happened.

It solves three problems:

| Problem | What Prahari does |
|---|---|
| **Growing bills.** Customers ask the same things again and again, and each answer is paid for. | Reuses safe answers from a cache at no cost. Sets a daily and monthly rupee limit for each app. |
| **Leaking personal data.** Customers type Aadhaar, PAN, phone numbers and UPI IDs into chats. | Hides those values before the AI company sees them, then puts them back in the answer. |
| **Provider outages.** When the AI company is down, your feature is down. | Switches to a backup provider in the same request, when you have set up more than one. |

"Prahari" means "guard" in Hindi.

### Who uses it

| Person | What they do in Prahari |
|---|---|
| **Admin** | Creates keys, sets budgets and policies, watches traffic in the dashboard |
| **Developer** | Points an app at Prahari and sends requests with a key |
| **Viewer** | Looks at the dashboard. Cannot change anything |
| **Your customer** | Nothing. They use your app and never see Prahari |

### Words you will meet

| Word | Meaning |
|---|---|
| **Key** | A secret text that starts with `pk_live_`. Your app sends it so Prahari knows which app is calling |
| **Policy** | A set of rules: how to treat personal data, caching, limits. Each key has one policy |
| **Budget** | The most a key may spend in a day or a month, in rupees |
| **Provider** | The company or service that runs the AI model |
| **Model alias** | A Prahari model name, such as `prahari/smart`, that stands for a list of providers |
| **Cache** | Stored answers that can be used again |
| **Token** | A small piece of a word. AI companies charge per token |
| **Placeholder** | The text that stands in for a hidden value, such as `[AADHAAR_1]` |
| **Request** | One question sent through Prahari, with its answer |

## What happens to every request

Every request passes these steps. The rest of this guide refers back to them. For a streamed answer, steps 9 and 10 run while the text is being sent, before step 8.

| Step | What happens | If it fails |
|---|---|---|
| 1. Check the key | Prahari looks up the key before it reads the message | `401` |
| 2. Check the request | The model exists and is allowed. The message has the right shape | `400`, `403`, `404` or `413` |
| 3. Rate limit | Too many requests or tokens this minute? | `429` |
| 4. Hide personal data | Each value becomes a placeholder. A **Block** policy stops the request here | `403`, or `503` when name hiding is on but not ready |
| 5. Look in the cache | Same or same-meaning question answered before? Then skip to step 9 | Continues without the cache |
| 6. Check the budget | Sets aside the likely cost, before spending it | `429` |
| 7. Ask the AI | Tries the first provider, then the backup if there is one | `503` or `502`. If the AI company rejects the request itself, your app gets the same `4xx` status with a general message |
| 8. Settle and store | Charges the real cost and keeps the safe answer for next time | The answer is still sent |
| 9. Check the answer | Removes phrases your policy bans, or replaces the answer | |
| 10. Put values back | Placeholders become the real values again | |
| 11. Record it | The request appears in the dashboard | Requests with a wrong key, broken JSON, a wrong `x-prahari-pii-mode` value or more than 1 MB are refused before this and are not listed |

Two results of this order are useful to know:

- **A cached answer is free.** The cache comes before the budget, so a repeat question still gets its answer when the budget is used up.
- **The AI company never gets the hidden values.** They are replaced before the cache and before the AI.

> **Important** Prahari checks the text of messages and the arguments of tool calls. It does not check other parts of a request, such as the `user` field, a message's `name`, tool descriptions or images. Do not put personal data there.

## Try it in two minutes

> **Try it live** Open the [live demo](/demo). No account needed.

The live demo runs three ready-made stories. The requests are real and go through the real gateway. Built-in simulated AI providers answer them, so no real money is spent. The costs you see are examples.

1. Open **Live demo** in the top menu, or **Demo** in the bar at the bottom on a phone.
2. Pick one of the three cards.
3. Click **Run scenario**.
4. Watch each step appear. Click **Show all steps** to skip the wait.
5. Read the summary at the end. Click **See these requests in the dashboard** to open them in **Requests** as a read-only viewer.

![The live demo with its three scenario cards](/guide-images/demo.webp)

| Scenario | What you see |
|---|---|
| **Cache that knows ₹500 from ₹5000** | Five requests. The first goes to the AI. The same question comes from the cache. A reworded question also comes from the cache. A ₹500 transfer goes to the AI. The ₹5000 version is refused by the cache because the amount differs |
| **Personal data never leaves** | One message with an Aadhaar, a PAN, a phone number and a UPI ID. You see what the customer typed, what the AI received, what it answered, and what the customer got back |
| **Survive a provider outage** | Six requests while the main provider is down. All six are answered by the backup. After five failures Prahari stops calling the broken provider |

You can run about six scenarios a minute. Playground messages use the same allowance. After that, or when many visitors are active, the page asks you to wait a few seconds.

The backend of the public site sleeps when nobody uses it. If a yellow bar says **The free-tier backend is waking up**, wait. It usually takes up to a minute, sometimes up to three.

## Sign in

### Look around as a viewer

> **Try it live** One click, no account.

1. Click **Sign in** in the top menu, or in the bar at the bottom on a phone.
2. Click **Continue as demo viewer (read-only)**.

You land on **Overview**. An amber bar says **Read-only demo**. You can open every page and use the Playground. The buttons that change things are hidden.

![The sign-in page with the demo viewer button and the admin form](/guide-images/sign-in.webp)

### Sign in as an admin

> **Admin** Uses the email and password set when Prahari was installed.

1. Click **Sign in**.
2. Type your email and password. The eye button shows the password while you check it.
3. Click **Sign in**.

If you are in the demo already, click **Sign in as admin** in the sidebar, or **Sign in** in the amber bar on a phone. After you sign in, you return to the page you were on.

| What you see | What it means |
|---|---|
| **Invalid email or password.** | Check both and try again |
| **Too many sign-in attempts.** | Five wrong tries for one account, or ten tries from one network, in a minute. Wait one minute |

A session lasts 8 hours. **Sign out** is the arrow icon at the bottom of the sidebar, or at the top on a phone. It signs an admin out on every device.

### What each role can do

| Action | Viewer | Admin and Owner |
|---|---|---|
| See overview, requests, keys, policies, audit trail | Yes | Yes |
| Use the Playground | Yes | Yes |
| Create, rotate or revoke a key | No | Yes |
| Change a budget or a policy | No | Yes |
| Purge the cache | No | Yes |

### Find your way around

| Page | Use it to |
|---|---|
| **Overview** | See spend, savings and live traffic |
| **Requests** | Find any request and see what happened to it |
| **API keys & budgets** | Give each app a key and a spending limit |
| **Policies** | Set the rules, purge the cache, read the audit trail |
| **Playground** | Send a message and see every decision |

On a phone, the same five pages are in a bar at the bottom. **API keys & budgets** is called **Keys** there. The sun or moon icon switches between light and dark.

## Create an API key

> **Admin** Viewers can see keys but not create them.

An app needs a key to call Prahari. Give each app its own key. Then you can stop one app without touching the others. Give each key a limit too: Prahari shows what a key spends only when it has one.

1. Open **API keys & budgets**.
2. Click **Create key**.
3. Type a **Name** that says which app uses it, such as `support-bot-prod`.
4. Choose a **Policy**. Start with `default`.
5. Set a **Daily limit (₹)** and a **Monthly limit (₹)**. Type digits only, such as `1000`, without a comma or ₹. Leave a box empty for no limit.
6. Click **Create key**.
7. Copy the key, then click **I have saved it**. Do not click outside the window or press Escape before you copy it: that closes it too.

![The Create API key window with a name, a policy and two limits](/guide-images/create-key.webp)

> **Important** The full key is shown once. Prahari keeps only a scrambled copy and cannot show it again. If you lose it, rotate the key to get a new one.

**You should see** the new key in the list with a green **active** label. Each limit you set has an empty bar. A limit you left empty says **No limit**.

Two keys are there from the start. `demo-support-bot` runs the Playground and the live demo. `docs-bot` runs Juno, the help assistant. Do not use either for your own app. The spend of `demo-support-bot` goes back to zero every hour, so its budget does not protect you.

You cannot give these two names to your own key, and you cannot revoke these two keys. You can rotate them.

### Keep a key safe

- Store it on your server, in an environment variable. Never put it in a web page or a mobile app, where anyone can read it.
- Do not paste it into chats, tickets or code.
- If it leaks, rotate it at once. See [Rotate or revoke a key](#rotate-or-revoke-a-key).

## Connect your app

> **Admin** You need a key from the step before.

Prahari speaks the same language as the OpenAI API. If your app uses an OpenAI library, you change two settings and the model name:

| Setting | Value |
|---|---|
| Base URL | Your Prahari address plus `/v1`, for example `https://prahari.example.com/v1` |
| API key | Your `pk_live_` key |
| Model | `prahari/smart` |

**Python**

```python
import os
from openai import OpenAI

client = OpenAI(
    base_url="https://prahari.example.com/v1",
    api_key=os.environ["PRAHARI_API_KEY"],
)

reply = client.chat.completions.create(
    model="prahari/smart",
    messages=[{"role": "user", "content": "How do I reset my password?"}],
)
print(reply.choices[0].message.content)
```

**Node.js**

```javascript
import OpenAI from "openai";

const client = new OpenAI({
  baseURL: "https://prahari.example.com/v1",
  apiKey: process.env.PRAHARI_API_KEY,
});

const reply = await client.chat.completions.create({
  model: "prahari/smart",
  messages: [{ role: "user", content: "How do I reset my password?" }],
});
console.log(reply.choices[0].message.content);
```

**curl**

```bash
curl -i https://prahari.example.com/v1/chat/completions \
  -H "Authorization: Bearer $PRAHARI_API_KEY" \
  -H "Content-Type: application/json" \
  -d '{"model":"prahari/smart","messages":[{"role":"user","content":"How do I reset my password?"}]}'
```

The [quickstart page](/docs) has the same examples and one for Java.

**You should see** a normal answer in your app, and a new line in **Requests** within a few seconds. Send the same question again: the line says **Cache: exact** and the cost is ₹0.

### Choose a model

| Model alias | What answers |
|---|---|
| `prahari/smart` | Real AI. Groq first, then Google Gemini if Groq fails. With only one of them set up, there is no backup. With none, a simulated one answers |
| `prahari/fast` | Simulated answers only. No real money is spent, but Prahari shows an example cost and counts it in the key's budget. Use it for tests, never for real customers |

`GET /v1/models` lists the aliases your key may use. Chat completions and this list are the only two addresses under `/v1`. Embeddings, audio, image and Responses API calls do not work.

### Stream the answer

Set `stream` to `true` to receive the answer word by word. An answer from the cache arrives in one piece. Hidden values are put back while the answer streams, also when a placeholder arrives in pieces.

In rare cases the AI changes a placeholder, for example to `[AADHAAR 1]`. Prahari then cannot match it, and your customer sees the placeholder instead of the value. This can happen in normal answers too.

### Use tools

Requests with `tools` (function calling) work. Personal data in tool arguments is hidden from the AI and put back before your app gets them. These requests are never cached, because their answers depend on live data.

### Read what Prahari did

Each successful answer carries headers that explain it. Some are sent only when they apply. An error carries `x-prahari-request-id` only, plus `Retry-After` when Prahari knows how long to wait.

| Header | What it tells you |
|---|---|
| `x-prahari-request-id` | The ID of this request. Open it in the dashboard at `/app/requests/` followed by the ID. The text shows there only when the policy stores it |
| `x-prahari-cache` | `exact`, `semantic`, `miss`, `guard_blocked` or `bypass`. `guard_blocked` means that a close stored answer was refused because a detail differed, and the AI answered instead; the request itself was not blocked. See [Save money with the cache](#save-money-with-the-cache) |
| `x-prahari-cache-similarity` | How close the nearest stored question was. 1 means the same. Not sent when nothing was compared |
| `x-prahari-provider` | Who answered, or `cache` |
| `x-prahari-redactions` | How many different personal values were hidden in the whole request, with the chat history |
| `x-prahari-redaction-types` | Which types, for example `AADHAAR=1,PAN=1`. Never the values |
| `x-prahari-cost-inr` | The cost in rupees. Not sent for streamed answers |
| `x-prahari-fallbacks` | How many providers failed or were skipped before one answered |
| `x-prahari-output-guard` | `mask=2` or `replace=1`: what the output guard did, and how many banned phrases it found. Not sent when it found none, or for a streamed answer that comes from the AI |

### Ask for stricter treatment

Your app can add these headers to one request. They can only make the rules stricter than the key's policy, never looser.

| Header | Effect |
|---|---|
| `x-prahari-cache-control: no-store` | Do not read or write the cache for this request |
| `x-prahari-pii-mode: redact` or `block` | Hide personal data, or refuse a request that has any. It looks for the types ticked in the key's policy |
| `x-prahari-show-redacted: true` | Send back the last user message as the AI received it, in `x-prahari-redacted-prompt` (base64url text). Only the first 2,000 characters are sent |

### Limits on one request

| Limit | Value |
|---|---|
| Size of the request | 1 MB |
| Messages in one request | 200 |
| Answers per request (`n`) | 1 |
| Time for a normal answer | 60 seconds per provider |
| Time for a streamed answer | 5 minutes, with at most 30 seconds of silence |

With two providers, a slow first one can take a minute or more before the backup starts. Give your app a time limit that allows for this.

Text requests work. Requests with images are not a supported feature, and Prahari does not hide anything inside an image.

## Set rules with policies

> **Admin** Viewers can read policies but not change them.

A policy is a set of rules. Every key follows one policy, and many keys can share one. Prahari starts with a policy named `default` that is safe for most apps.

![The policies page with a policy card and the audit trail](/guide-images/policies.webp)

**To create a policy:** open **Policies**, click **New policy**, fill in the form and click **Save policy**.

**To change one:** click **Edit** on its card. The change reaches every key that uses it within seconds. Your app does not need a restart.

A policy cannot be deleted, and two policies cannot have the same name. The Playground, the live demo and Juno use `default` at the start, so a change to it changes them too.

A key's policy is chosen when you create the key. The dashboard cannot move a key to another policy yet. Create a new key with the right policy, move your app to it, then revoke the old key.

### Every setting in a policy

| Setting | What it does | In a new policy |
|---|---|---|
| **Name** | Up to 60 characters | Empty |
| **Personal data** | Redact, Block or Allow | Redact |
| **Types to hide** | Which kinds of personal data to look for | All except passwords and keys, and person names |
| **Deny-list terms** | Your own words to hide, such as a client name | None |
| **Banned phrases in answers** | Words the AI must not say to your customers | None |
| **Cache responses** | Use stored answers again | On |
| **Semantic cache (similar wording, identical details)** | Also match questions with the same meaning | On |
| **Similarity threshold** | How close two questions must be. Higher is stricter. 0.50 to 1.00 | 0.90 |
| **Cache TTL (seconds)** | How long to keep an answer. 60 seconds to 30 days. A change applies to new answers only | 86,400 (one day) |
| **Requests per minute** | Most requests per key each minute | 60 |
| **Tokens per minute** | Most tokens per key each minute | 100,000 |
| **Allowed models** | Which aliases the key may use. None ticked means all | All |
| **Store redacted prompts and responses in the request log** | Keep the masked text so you can read it in **Requests** | Off |

The ready-made `default` policy allows 120 requests and 200,000 tokens a minute. The other values are the same.

### Choose how to treat personal data

| Mode | What happens | Use it when |
|---|---|---|
| **Redact** | Values are hidden from the AI and put back in the answer | Almost always |
| **Block** | A request with any ticked type of personal data is refused with `403 pii_blocked` | The app should never receive such data |
| **Allow** | The message goes to the AI unchanged. Personal data is not hidden | You fully trust the provider, such as a model on your own servers |

**Before you choose Block:** Prahari checks the whole request, not only the new message. A phone number in your system instructions blocks every request. A refused message that stays in the chat history blocks the next one too, so remove it before you send again.

**Before you choose Allow:** your deny-list and name hiding are not used. Prahari does not cache a request in which it finds one of the pattern types, such as a PAN or a phone number. Passwords and keys are treated the same way when their type is ticked. Deny-list words and names can reach the cache and the request log as typed.

![The policy form with the three personal data modes and the types to hide](/guide-images/policy-pii.webp)

### Which personal data Prahari finds

| Type | Example | Notes |
|---|---|---|
| Aadhaar | `2345 6789 0124` | The check digit must be right, unless the word "Aadhaar" is just before the number. 16-digit Virtual IDs need the word too |
| PAN | `ABCPE1234F` | A GSTIN is hidden as well, because it contains a PAN |
| Card number | `4111 1111 1111 1111` | The check digit must be right |
| UPI ID | `ravi.kumar@okaxis` | |
| IFSC | `HDFC0001234` | Capital letters only |
| Phone | `+91 98765 43210` | Indian mobile numbers, written together or as 5 + 5 digits, with or without +91. Not landlines or foreign numbers |
| Email | `ravi@example.com` | |
| Bank account | `a/c no 123456789012` | 9 to 18 digits, right after words such as "a/c no", "Acc. No." or "account number is" |
| Postal address | `Flat 302, MG Road, Pune 411001` | Needs a word such as road, nagar, sector or flat, and must end with a 6-digit PIN code |
| Deny-list terms | `Project Orion` | Words you add yourself |
| Passwords and keys | `password: Rain@2020` | Off by default: tick **Passwords and keys** in the policy. Finds passwords, API keys, tokens and private keys that have a label or a known format |
| Person names | `Priya Sharma` | Off by default. See below |

Prahari does not find everything. Dates of birth, passport, voter ID and driving licence numbers, and an illness described in words all go through. Names go through unless you turn them on. Add your own important words to the deny-list.

### Hide person names

Names have no fixed shape, so a small AI model on your own server finds them. It is off by default because it needs about 110 MB more memory. It can miss a name or hide a wrong word.

1. The person who runs the server runs `./scripts/fetch-name-model.sh` once. The Docker image already has the model.
2. They set `PRAHARI_PII_NAMES_ENABLED=true` and restart the server.
3. Edit the policy and turn on **Person names**.
4. Save.

If the model is still loading, too busy or failed to load, requests that need it get `503 pii_detector_unavailable`. Nothing is sent to the AI without the check. Name hiding is off on the public site.

### Hide your own words

Use the deny-list for words that must not leave your company, such as a client or a project.

1. Edit the policy.
2. Keep **Deny-list terms** turned on.
3. Type one term on each line, such as `Project Orion`. A comma also starts a new term.
4. Save.

In **Redact** mode the AI sees `[CUSTOM_1]` instead, and your customer still sees the real words. In **Block** mode a request with one of these words is refused. In **Allow** mode the list is not used. Terms match whole words in any case. A policy can have 100 terms of 2 to 64 characters.

### Stop the AI from saying something

The output guard checks answers. Use it for phrases such as "guaranteed returns" or a competitor's name.

1. Edit the policy.
2. Type the phrases under **Banned phrases in answers**, one on each line. A comma also starts a new phrase.
3. Choose what happens:
   - **Mask the phrase:** the phrase becomes `[REMOVED]`. The rest of the answer stays.
   - **Replace the answer:** your customer gets your **Safe reply** instead of the answer. If you leave it empty, customers see "Sorry, I can't help with that here. Please contact support."
4. Save.

![The output guard settings with two banned phrases](/guide-images/policy-output.webp)

A policy can have 50 phrases of 2 to 80 characters. The guard also checks cached answers, so a new phrase works at once. It matches the exact words, not the idea behind them.

> **Important** With **Replace the answer** and streaming, the words before the phrase are already on your customer's screen. The answer stops there and the safe reply follows. To replace the whole answer every time, do not stream.

Do not put the same word in the deny-list and in the banned phrases. The guard checks the answer while the word is still hidden, so your customer would see it. The guard does not check tool arguments.

### Policies to copy

| For | Settings |
|---|---|
| **Customer support bot** | Redact, cache and semantic cache on, threshold 0.90 |
| **Investment or insurance app** | Redact, banned phrases "guaranteed returns" and "risk-free", **Replace the answer** with a safe reply, no streaming |
| **Internal tool with client names** | Redact, deny-list with client and project names |
| **Public form that must not collect personal data** | Block |
| **Creative writing** | Redact, cache off, a low daily budget on the key |

## Set budgets and limits

### Change a budget

> **Admin** Viewers can see how much of each budget is used.

1. Open **API keys & budgets**.
2. Click **Budget** next to the key.
3. Type new limits. Type digits only. Leave a box empty for no limit. `0` stops every call to an AI, also a simulated one.
4. Click **Save**. The new limit works at once.

![Keys with their daily and monthly budget bars](/guide-images/keys.webp)

The bars show how much is used. They turn amber at 70% and red at 90%.

### How budgets work

- Prahari sets the likely cost aside before it calls the AI, then charges the real cost. This stops many requests at the same moment from slipping past the limit together.
- The amount set aside is an estimate, so a long answer can take the spend a little over the limit. Set `max_tokens` in your app to keep the estimate close.
- When the next request does not fit, the app gets `429 insufficient_quota`. Answers from the cache still work. There is no `Retry-After`, because waiting a few seconds does not help.
- The day starts at midnight in India. The month starts on the 1st.
- Prahari counts spend only while a limit is set, for the day and the month separately. Removing a limit keeps what was counted. What the app spends without a limit is not added later. To follow the spend without stopping the app, set a very high limit.
- Costs are estimates from public price lists, in rupees. They are not a bill.

### Rate limits

A rate limit protects you from a sudden flood. A budget protects you from a slow leak. Rate limits are in the policy and apply to each key by itself.

When a key goes too fast, the app gets `429 rate_limit_exceeded` with a `Retry-After` header. It says how many seconds to wait. The official OpenAI libraries try again by themselves, a few times. Capacity comes back bit by bit, not all at once at the start of a minute.

Every request counts, also one that the cache answers or that is refused later. Tokens are counted before the call: your messages plus `max_tokens`, or 512 when you do not set it. What is not used is not given back, so a high `max_tokens` uses up the limit faster.

## Test prompts in the Playground

> **Try it live** [Sign in as the demo viewer](/login?demo=1&next=/app/playground) and open **Playground**.

The Playground sends one message through every step except the rate limit and shows each decision. Use it to test a policy before your customers do.

1. Open **Playground**.
2. Type a message, or click one of the examples.
3. Choose a **Model**. Simulated models cost no real money, though an example cost is shown. A model marked **uses real quota** calls a real AI and shares a small daily allowance.
4. Turn on **Bypass cache** if you always want a new answer.
5. Click **Send**, or press ⌘ + Enter (Ctrl + Enter on Windows).

![A Playground result: what the provider saw next to what you received](/guide-images/playground.webp)

| Part of the result | Meaning |
|---|---|
| **What the provider saw** | Your message after hiding. Placeholders are coloured. For a cached answer, nothing was sent: this is what would have been |
| **What you received** | The final answer with the real values back |
| **Redactions** | Which types were hidden, and how many |
| **Cost (list price)** and **Saved by cache** | What this answer cost, or what the cache saved |
| **Similarity** | How close the nearest stored question was |
| Labels at the bottom | Each provider that was tried, and how it went |

Good to know:

- The Playground always uses the `demo-support-bot` key and its policy, which is `default` at the start. To test another policy, call the API with a key that uses it.
- It sends one message at a time. It is not a chat with memory.
- A message can have 4,000 characters. The page keeps your last 20 results until you leave it.
- You can send about 20 messages a minute. Live demo runs use the same allowance.

## Save money with the cache

You do not need to do anything to use the cache. It is on in every new policy.

### The five results

| In the dashboard | In the header | What happened | Cost |
|---|---|---|---|
| **Cache: exact** | `exact` | The same question was answered before | ₹0 |
| **Cache: semantic** | `semantic` | A question with the same meaning and the same details was answered before | ₹0 |
| **Cache: miss** | `miss` | Nothing suitable was stored. The AI answered | Normal |
| **Guard refused** | `guard_blocked` | A stored question looked very close, but a detail was different. The AI answered | Normal |
| **No cache** | `bypass` | The cache was off or not allowed for this request, or the request was refused first | Normal, or ₹0 if refused |

### Why "Guard refused" is good news

"Transfer ₹500 to Ravi" and "Transfer ₹5000 to Ravi" look almost the same to a computer. A simple cache would give the ₹500 answer to both. Prahari compares the details first: amounts, dates, names, IDs, and words such as "not" or "enable" and "disable". If one differs, it asks the AI again.

The check is careful, not perfect. If your app cannot accept any risk, turn off **Semantic cache** and keep the exact cache.

### When the cache is not used

- **Cache responses** is off in the policy.
- The request asks for creative answers (`temperature` above 0.3).
- The request uses tools, or asks for `logprobs`.
- The app sent `x-prahari-cache-control: no-store`.
- The policy is **Allow**, or hides only some types, and the request has personal data that stays visible.
- The last message is not from the user, or the chat has an image or audio.

Some answers are not stored either: one that was cut off, for example by `max_tokens`, or one that broke off.

Long messages (over 128 tokens, about 100 words) use the exact cache only.

### What counts as the same question

Everything before the last message must be the same too: the model, your system instructions, the earlier chat and the settings. So the cache helps most with the first question of a chat. Two customers who ask the same question share an answer, even with different Aadhaar numbers. Each one gets their own number back.

> **Important** All keys share one cache. Two apps with the same model, instructions and settings can get each other's stored answers. If an answer depends on who asks or on live data, such as an account balance, send `x-prahari-cache-control: no-store`.

### Purge the cache

> **Admin** Do this when your facts change, such as a new refund policy.

1. Open **Policies**.
2. Click **Purge cache**, then confirm.

Every stored answer is deleted. The next questions go to the AI again.

## Check every request

> **Try it live** [Open Requests as the demo viewer](/login?demo=1&next=/app/requests).

**Requests** lists every call that had a valid key and a readable request, newest first. Calls refused with `401` or `413`, or for broken JSON or a wrong `x-prahari-pii-mode` value, are not here. New calls appear by themselves.

![The requests list with filters, cache results and costs](/guide-images/requests.webp)

| Column | Meaning |
|---|---|
| **Time** | When it finished. Hold the pointer over it for the exact time |
| **Model** | The alias the app asked for |
| **Provider** | Who answered, or `cache` |
| **Cache** | One of the [five results](#the-five-results) |
| **PII masked** | Types and counts of hidden values |
| **Attempts** | How many providers were tried or skipped. More than 1 means the first one did not answer. 0 means no AI was called |
| **Latency** | Time inside Prahari, including the AI |
| **Cost** | In rupees |
| **Status** | `200` is good. Others are in [Fix a problem](#fix-a-problem) |

**To find a request,** use the three filters: model, status and cache result. **Clear filters** removes them. **Load more** shows older ones, 50 at a time. The list does not show which key made a call. If you know the request ID, open `/app/requests/` followed by the ID.

### Open one request

Click a line to see everything about it.

![One request with its details, step timings and provider attempts](/guide-images/request-detail.webp)

| Part | What it shows |
|---|---|
| **Top line** | The request ID with a **Copy ID** button, the time, the model, and whether it was streamed |
| **Details** | Latency, similarity, provider, tokens in and out, cost, savings, hidden types. The output guard or the error, if there was one |
| **Pipeline stages** | A bar for each step, so you can see where the time went. Most of it is the AI |
| **Provider attempts** | Each provider in order: **success**, **failed** with its code, **rejected** when it refused the request itself, or **skipped (circuit open)** |
| **Content** | The last user message after masking, and the answer before values were put back. Earlier messages and system instructions are not kept |

If **Content** says **Content storage disabled by policy**, the policy does not keep text. Turn on **Store redacted prompts and responses in the request log** to keep it for new requests. You also see this when there is no text to show, such as the answer of a failed request.

Stored text is masked and cut at 8,000 characters. Anything Prahari does not recognise as personal data is stored as typed. Personal data that the AI writes by itself in an answer is not searched for in **Redact** mode, so it can be stored too. The public site keeps this off.

With an **Allow** policy, or when some types are not ticked, the AI received the real values, but this page still shows them masked.

### How long records are kept

Requests are kept for 7 days. The audit trail is kept for 180 days.

## Watch spend and savings

> **Try it live** [Open Overview as the demo viewer](/login?demo=1).

**Overview** answers one question: is Prahari doing its job? Choose **Last hour**, **Last 24 hours** or **Last 7 days** at the top.

![The overview with savings, cache hit rate and charts](/guide-images/overview.webp)

| Tile | Meaning |
|---|---|
| **Saved** | What cached answers would have cost |
| **Cache hit rate** | Share of requests answered from the cache, and how many unsafe matches were refused |
| **Requests** | How many were recorded, and how many ended in an error. Requests that Prahari refused on purpose count as errors too |
| **Spent** | Estimated cost of AI calls |
| **p95 latency** | 95 of 100 requests were faster than this. p50 is the middle one |
| **p95 cache hit** | The same for cached answers, next to AI calls |
| **PII values masked** | Personal values hidden from the AI |
| **Failovers** | Requests where the first provider did not answer and Prahari moved to the next one. The backup answered most of them. With only one provider this stays 0, so look at the errors in **Requests** instead |

Below the tiles, two charts show requests with cache hits, and cost with savings. **Live requests** starts empty and shows requests as they finish while the page is open, up to the latest 20. Click one to open it. The live feed never carries the text of a message.

### What to look for

| You see | Likely reason | What to do |
|---|---|---|
| Low cache hit rate | Long chats, high temperature, or very different questions | Lower the temperature to 0.3 or less. Keep system instructions the same for all customers |
| Many **Guard refused** | Customers ask similar questions with different amounts or names | Nothing. This is the guard at work |
| Failovers going up | The main provider has trouble | Open a request and read **Provider attempts** |
| Spend jumps | A new feature, or a loop in an app | Check the budget bars to find the key, then lower its limit. The bars work only for keys that have a limit |

## Stay up when a provider is down

You need two real providers. On your own Prahari, `prahari/smart` has a backup only when both Groq and Gemini are [set up](#use-real-ai). The public site has both. After that there is nothing to do.

1. Prahari calls the first provider.
2. If it fails, is too slow or is too busy, Prahari calls the next one in the same request. Your app gets one normal answer.
3. If a provider keeps failing (half or more of its last 20 calls) or is very slow (80% or more take over 20 seconds), Prahari stops calling it for 15 seconds. It decides after at least 5 calls. This is an open circuit. Requests go straight to the backup. Without a backup, they get `503`.
4. Prahari then tries it again with two calls. If they work, it returns to normal.

If every provider fails, the app gets `503 all_providers_failed`, or `502` if the last one refused Prahari's own key or model name. If an answer breaks in the middle of a stream, Prahari cannot switch, because your customer has already seen part of it. The app gets an error inside the stream and should ask again.

## Rotate or revoke a key

> **Admin** Viewers do not see these buttons.

| | Rotate | Revoke |
|---|---|---|
| **Use it when** | A key leaked, or on a regular schedule | An app is retired |
| **What happens** | You get a new key. The old one stops at once | The key stops at once |
| **Budget and policy** | Kept. Today's and this month's spend carry over. The old key stays in the list, marked **revoked** | The key stays in the list, marked **revoked**. It cannot be deleted |
| **Can you undo it?** | No | No |

**To rotate:** click **Rotate** next to the key, copy the new key, and put it in your app.

> **Important** Rotate has no confirmation and no overlap. The old key stops as soon as you click. For a change without a break, create a second key, move your app to it, then revoke the old one.

The built-in keys `demo-support-bot` and `docs-bot` can be rotated at any time. The Playground, the live demo and Juno use the new key at once. They cannot be revoked, because these features stop without them.

**To revoke:** click **Revoke**, then **Revoke key**. Apps that use it get `401`.

## See what changed

> **Try it live** [Open Policies as the demo viewer](/login?demo=1&next=/app/policies). The **Audit trail** is on the right, or below the policies on a small screen.

Every change to a key, a policy or the cache is written down. Prahari has no way to edit an entry. Sign-ins are not listed.

The page shows what changed and about how long ago, such as `5d ago`. It does not show the exact date or who did it. For a rotated or revoked key, or a new budget, it does not show the key's name either.

| Entry | Meaning |
|---|---|
| `key.created` | A new key |
| `key.rotated` | A key was replaced |
| `key.revoked` | A key was stopped |
| `key.budget_changed` | New limits |
| `key.policy_changed` | A key moved to another policy |
| `policy.created`, `policy.updated` | A policy was added or changed |
| `cache.purged` | Stored answers were deleted, with the count |

The page shows the latest 100 entries. The full key and the text of messages are never in it.

## Ask Juno

> **Try it live** Click **Ask Juno about Prahari** at the top of a public page. On a phone or tablet it is **Ask Juno** in the bar at the bottom.

Juno is the help assistant. It answers questions about Prahari from the project's own documents, including this guide.

1. Click the button, or press ⌘ + K (Ctrl + K on Windows). There is no Juno button on the sign-in page, and Juno is not in the dashboard.
2. Type a question of up to 300 characters.
3. Read the answer. The small numbers jump to the sources under the answer. Click a source to open it.

![Juno with suggested questions](/guide-images/juno.webp)

When Juno writes an answer, your question goes through Prahari too, so it is masked, cached and recorded. If Juno cannot answer from the documents, it says so and lists the closest sections. Each question stands alone, so include the details every time. Closing the panel clears the conversation.

Each visitor can ask 6 questions a minute. All visitors share about 200 written answers a day. When they are used up, Juno still lists the closest sections. On your own Prahari, Juno writes answers only when a real AI provider is set up.

## See it in a real app

> **Try it live** Open [PaySetu Support](https://paysetu-support.vercel.app).

PaySetu is a made-up payments company. Its support chat uses Prahari the way your app would. The panel **What Prahari did** explains each answer.

![The PaySetu chat with the panel that explains each answer](/guide-images/paysetu.webp)

Click these in order. Each button starts a new chat by itself, because the cache works on whole conversations. On a phone, the **Prahari** button opens the panel.

| Click | What you see under the answer |
|---|---|
| **Common question** | **New question**, or **Answered from cache** if someone asked it before |
| **Common question** again | **Answered from cache**, at ₹0 |
| **Same meaning** | **Answered from cache (same meaning)** |
| **Personal details** | **Masked PAN, Aadhaar** (the order can differ). In the panel, **Sent to AI** shows the message as the AI received it |
| **Amount ₹500**, then **Amount ₹5,000** | The second one says **Cache refused: details differ**, or **Answered from cache** if someone asked the ₹5,000 question in the last day. It never gets the ₹500 answer |

**Open in Prahari dashboard** opens that exact request. Chats stay in your browser tab and are gone when you close it. You can send 8 messages a minute and 60 a day.

## Common situations

| Situation | What Prahari does | What you do |
|---|---|---|
| 200 customers ask how to reset a PIN | The first question goes to the AI. Later ones with the same or very close wording usually come from the cache | Nothing |
| A customer types an Aadhaar number | The AI sees `[AADHAAR_1]`. The customer sees the number | Nothing |
| An app must never receive personal data | Refuses the message | Set the policy to **Block** and show a friendly text for `pii_blocked` |
| A test script runs all night | Stops at the daily budget | Set a small daily limit on test keys |
| The main AI company is down | The backup answers, if you set up two providers | Nothing. Check **Failovers** later |
| A key is posted in a public chat | | **Rotate** it at once |
| The AI promises "guaranteed returns" | Removes the phrase or sends your safe reply | Add it to **Banned phrases in answers** |
| Your refund rules change | Old answers may stay for up to a day | **Purge cache** |
| A customer says an answer was wrong | | Save the `x-prahari-request-id` header in your app. Open `/app/requests/` followed by that ID and check whether the answer came from the cache |
| You want to check whether a limit was changed | Keeps the change for 180 days | Open the **Audit trail**. It shows the new limits and about how long ago, not the key's name |

## Fix a problem

### Errors your app can get

Errors have the same shape as OpenAI errors, so your library already understands them.

```json
{"error": {"message": "The daily budget for this API key is exhausted.",
           "type": "insufficient_quota", "param": null, "code": "insufficient_quota"}}
```

| Status and code | Why | What to do |
|---|---|---|
| `400 invalid_request` | The request has the wrong shape: broken JSON, no model, no messages, more than 200 messages, `n` above 1, a `max_tokens` that is not a positive whole number, message content Prahari cannot read, or a wrong `x-prahari-pii-mode` value | Read `message` |
| `400` or another `4xx`, `rejected` | The AI provider refused the request, for example for a setting it does not support. No backup is tried | Fix the request. The message does not say which setting was refused, so remove optional settings one by one |
| `401 invalid_api_key` | The key is missing, wrong or revoked | Check the key in your app |
| `403 pii_blocked` | The policy is **Block** and the request has personal data | Ask the customer to remove it. Check your system instructions and the chat history too |
| `403 model_not_allowed` | The policy does not allow this model | Change the model or the policy |
| `404 model_not_found` | No such model alias | Use `prahari/smart` |
| `413 request_too_large` | Over 1 MB | Send less history |
| `429 rate_limit_exceeded` | Too fast | Wait as long as `Retry-After` says, or raise the limit in the policy |
| `429 insufficient_quota` | Budget used up | Raise the budget, or wait for the next day or month |
| `500 internal_error` | Something broke in Prahari, such as its database | Try again. Give the request ID to the person who runs the server |
| `502 all_providers_failed` | The last provider tried refused Prahari's own key or model name | Check the provider settings on the server |
| `503 all_providers_failed` | Every provider is down or busy | Try again after a short wait. If there is a `Retry-After` header, wait that long |
| `503 pii_detector_unavailable` | The name model is not ready | Wait as long as `Retry-After` says. If it goes on, check the server |

A streamed answer can also break after it started. The status was already `200`, so the error comes as a `data:` line in the stream with the type `upstream_error`. Ask again. The dashboard shows `502` for it.

The dashboard can also show `499 client_disconnected`. Your app closed the connection before the answer was complete.

### Problems in the dashboard

| You see | Why | What to do |
|---|---|---|
| **The free-tier backend is waking up** | The public site slept | Wait up to three minutes |
| **The live demo is turned off on this server** | The server runs with `PRAHARI_DEMO_ENABLED=false` | Sign in and use the Playground |
| **Prahari uses this name for its own key** | `demo-support-bot` and `docs-bot` are reserved | Choose another name |
| **Prahari needs this key for its own features** | You tried to revoke a built-in key | Rotate it instead |
| No **Create key** or **Edit** button | You are a viewer | Sign in as an admin |
| **Content storage disabled by policy** | The policy does not keep text, or there was no text to keep | Turn on storing in the policy |
| **Too many demo runs right now** | More than about 6 scenarios in a minute, or many visitors at once | Wait a few seconds |
| **Today's free real-model demo quota is used up** | The Playground's real AI allowance is gone | Use `prahari/fast` |
| **Person names** cannot be ticked | The name model is off, or did not load | See [Hide person names](#hide-person-names) |
| The same question is never cached | Temperature is high, the chat history differs, the answer was cut off, or the cache is off | See [When the cache is not used](#when-the-cache-is-not-used) |

## Set up your own Prahari

You need your own Prahari to create keys and policies. It is free and open source. This takes about 15 minutes. You need [Docker](https://www.docker.com), Java 21, Node.js 22 and Git. The commands are for a Mac or Linux terminal. On Windows, use WSL. Docker must be running, and the ports 5432, 8080, 9091 and 5173 must be free.

**1. Get the code and the language model**

```bash
git clone https://github.com/dev-jeeva1225/prahari-ai.git
cd prahari-ai
cp .env.example .env
./scripts/fetch-embedding-model.sh
```

**2. Choose your sign-in.** Open `.env` in an editor and set these two lines. Add them if they are not there. The password needs 12 to 72 characters. Keep the single quotes, and do not use a single quote in the password.

```bash
PRAHARI_ADMIN_EMAIL=you@example.com
PRAHARI_ADMIN_PASSWORD='choose-a-long-password'
```

**3. Start the database and the backend**

```bash
docker compose -f deploy/docker-compose.yml up -d postgres
cd backend
set -a; source ../.env; set +a
./mvnw spring-boot:run
```

Wait for the line `Started PrahariGatewayApplication`.

**4. Start the dashboard** in a second terminal, opened in the folder where you ran `git clone`

```bash
cd prahari-ai/frontend
npm install
npm run dev
```

**5. Sign in** at `http://localhost:5173/login` with the email and password from step 2. Your API address is `http://localhost:8080/v1`.

**You should see** the Overview page without the amber read-only bar. Now [create your first key](#create-an-api-key).

### Use real AI

Without a provider key, simulated answers are used. To get real ones, get a free key from Groq or Google AI Studio, add it to `.env` and restart the backend:

```bash
GROQ_ENABLED=true
GROQ_API_KEY=your-groq-key
GEMINI_ENABLED=true
GEMINI_API_KEY=your-gemini-key
```

Turn on both. Groq answers first and Gemini is the backup. With only one, leave out the lines of the other. There is no backup then.

### Put it on the internet

The [deployment guide](https://github.com/dev-jeeva1225/prahari-ai/blob/main/docs/DEPLOYMENT.md) shows how to host it for free on Render, Neon and Vercel. Before real customers use it:

- Set `PRAHARI_SECURITY_JWT_SECRET` and `PRAHARI_SECURITY_KEY_PEPPER` to two different random values. Make each one with `openssl rand -base64 48`. Do not change the pepper later: every API key would stop working.
- Set `PRAHARI_SECURE_COOKIES=true`. The dashboard then needs HTTPS. Prahari does not start if the two values above are missing, short, equal or the samples.
- Decide about the public demo. It is on at the start. Anyone who can reach the dashboard, or the `/api` addresses of the backend, can then sign in as the demo viewer and see your requests, any stored masked text, your keys without the secrets, and your policies with their deny-list words. The live demo, the Playground and Juno need no account either. The Playground and Juno can use your provider key.
- To close it, set `PRAHARI_DEMO_ENABLED=false` and restart. The demo viewer cannot sign in any more, open demo sessions end, and the live demo stops. The Playground then works only for people who are signed in. Set `PRAHARI_ASK_ENABLED=false` to turn Juno off too. For the most protection, let the internet reach only `/v1`.
- Give every key a budget.

To change the admin password, change `PRAHARI_ADMIN_PASSWORD` in `.env` (or in the environment variables of your host) and restart. There is no page for it in the dashboard. Everyone signed in with the old one is signed out. A password shorter than 12 characters is ignored and the old one stays. Do not change the email to replace an admin: that adds a second admin, and the old one can still sign in.

## Questions and answers

**Does Prahari store my customers' personal data?**
It does not store the values it recognises. The cache and the request log hold masked text. The link between a placeholder and its value lives in memory during the request, then it is gone. Values it does not recognise, and personal data that the AI writes by itself, can be in the stored text. An **Allow** policy hides nothing from the AI.

**Can the AI company see personal data?**
Not the types Prahari finds, when the policy is **Redact** and the type is ticked. See [Which personal data Prahari finds](#which-personal-data-prahari-finds). Prahari checks message text and tool arguments only, not images or other fields.

**Will my app be slower?**
Prahari adds a small amount of time for its checks. Repeat questions are much faster, because no AI is called. The **Pipeline stages** of any request show the exact times.

**What if Prahari itself is down?**
Your app cannot reach the AI through it. On free hosting, Prahari also sleeps when nobody uses it, and the first request can take a minute or more. Set a time limit in your app and show a friendly message.

**Does it work with languages other than English?**
Messages in any language go through. Number-based types such as Aadhaar are found in any text, also with Devanagari digits. The semantic cache and name finding work best in English.

**Can I add more people to the dashboard?**
Not from the dashboard yet. The admin account comes from the settings, and the demo viewer is shared. You can [turn the demo viewer off](#put-it-on-the-internet).

**Does Prahari stop prompt attacks?**
No. It does not detect messages that try to trick the AI. It controls personal data, cost, limits and banned phrases.

**Are the rupee amounts exact?**
They are estimates from public prices at a fixed exchange rate. Compare them with your provider's bill.

**Is it free?**
Prahari is open source under the MIT licence. You pay only for your own hosting and AI provider.
