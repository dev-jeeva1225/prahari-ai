import { useState, type ReactNode } from 'react'
import { CopyButton } from '@/components/CopyButton'
import { Card } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'

type Lang = 'curl' | 'python' | 'node' | 'java'

function snippets(base: string): Record<Lang, string> {
  return {
    curl: `curl ${base}/chat/completions \\
  -H "Authorization: Bearer $PRAHARI_API_KEY" \\
  -H "Content-Type: application/json" \\
  -d '{
    "model": "prahari/fast",
    "messages": [{"role": "user", "content": "How do I reset my password?"}]
  }' -i`,
    python: `from openai import OpenAI

client = OpenAI(base_url="${base}", api_key="pk_live_...")

response = client.chat.completions.create(
    model="prahari/fast",
    messages=[{"role": "user", "content": "How do I reset my password?"}],
)
print(response.choices[0].message.content)

# Streaming works the same way
for chunk in client.chat.completions.create(
    model="prahari/fast", stream=True,
    messages=[{"role": "user", "content": "Explain UPI in one line"}],
):
    print(chunk.choices[0].delta.content or "", end="") if chunk.choices else None`,
    node: `import OpenAI from "openai";

const client = new OpenAI({ baseURL: "${base}", apiKey: process.env.PRAHARI_API_KEY });

const { data, response } = await client.chat.completions
  .create({
    model: "prahari/fast",
    messages: [{ role: "user", content: "How do I reset my password?" }],
  })
  .withResponse();

console.log(data.choices[0].message.content);
console.log("cache:", response.headers.get("x-prahari-cache"));`,
    java: `import java.net.URI;
import java.net.http.*;

var body = """
    {"model": "prahari/fast",
     "messages": [{"role": "user", "content": "How do I reset my password?"}]}
    """;
var request = HttpRequest.newBuilder(URI.create("${base}/chat/completions"))
    .header("Authorization", "Bearer " + System.getenv("PRAHARI_API_KEY"))
    .header("Content-Type", "application/json")
    .POST(HttpRequest.BodyPublishers.ofString(body))
    .build();
var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
System.out.println(response.headers().firstValue("x-prahari-cache").orElse("?"));
System.out.println(response.body());`,
  }
}

const responseHeaders: [string, string][] = [
  ['x-prahari-request-id', 'Unique id; search for it in the dashboard request explorer.'],
  ['x-prahari-cache', 'exact, semantic, miss, guard_blocked (similar entry refused because details differed) or bypass.'],
  ['x-prahari-cache-similarity', 'Cosine similarity of the closest cached prompt, when a semantic lookup ran.'],
  ['x-prahari-provider', 'Provider that answered, or "cache".'],
  ['x-prahari-redactions', 'Number of personal data values masked before the call.'],
  ['x-prahari-redaction-types', 'Masked types and counts, never the values, e.g. AADHAAR=1,PAN=1.'],
  ['x-prahari-cost-inr', 'Cost of this call at list price, in rupees (non-streaming responses).'],
  ['x-prahari-fallbacks', 'Present when one or more providers failed or were skipped before success.'],
]

const requestHeaders: [string, string][] = [
  ['x-prahari-cache-control: no-store', 'Skip the cache for this request (no read, no write).'],
  ['x-prahari-pii-mode: redact | block', 'Make PII handling stricter for this request. It can never be looser than the key\'s policy.'],
]

const errors: [string, string, string][] = [
  ['401', 'invalid_api_key', 'Missing, malformed, revoked or expired key. Checked before the body is read.'],
  ['403', 'pii_blocked', 'The key\'s policy is BLOCK and the request contains personal data. The response lists the types, never the values.'],
  ['403', 'model_not_allowed', 'The key\'s policy does not allow this model alias.'],
  ['404', 'model_not_found', 'Unknown model alias. The message lists the available ones.'],
  ['429', 'rate_limit_exceeded', 'Request or token rate limit hit. Honour the Retry-After header (seconds).'],
  ['429', 'insufficient_quota', 'The key\'s daily or monthly ₹ budget is used up.'],
  ['503', 'all_providers_failed', 'Every provider in the alias\'s fallback chain failed or has an open circuit.'],
]

const aliases: [string, string][] = [
  ['prahari/fast', 'Low-latency chain: primary provider, then fallback.'],
  ['prahari/smart', 'Higher-quality chain with the same fallback behaviour.'],
]

export function DocsPage() {
  const [lang, setLang] = useState<Lang>('python')
  const base = `${window.location.origin}/v1`
  const code = snippets(base)[lang]

  return (
    <div className="mx-auto max-w-4xl px-4 py-12 sm:px-6">
      <h1 className="text-3xl font-semibold tracking-tight">Quickstart</h1>
      <p className="mt-2 text-slate-600 dark:text-slate-400">
        Prahari implements the OpenAI chat completions API. Keep your SDK and change two settings: the base URL and the
        API key. Create keys in the dashboard under API keys.
      </p>

      <Card className="mt-8 overflow-hidden">
        <div className="flex items-center justify-between border-b border-slate-100 px-3 dark:border-slate-800">
          <div role="tablist" aria-label="Language" className="flex">
            {(['python', 'node', 'java', 'curl'] as const).map((l) => (
              <button
                key={l}
                role="tab"
                aria-selected={lang === l}
                onClick={() => setLang(l)}
                className={cn(
                  'cursor-pointer border-b-2 px-3 py-3 text-sm font-medium capitalize',
                  lang === l ? 'border-brand-600 text-brand-700 dark:text-brand-400' : 'border-transparent text-slate-500',
                )}
              >
                {l === 'node' ? 'Node.js' : l}
              </button>
            ))}
          </div>
          <CopyButton value={code} />
        </div>
        <pre className="overflow-x-auto bg-slate-950 p-5 text-sm leading-relaxed text-slate-100">
          <code>{code}</code>
        </pre>
      </Card>

      <Section title="Model aliases">
        <Table head={['Alias', 'What it does']} rows={aliases} mono={0} />
        <p className="mt-2 text-sm text-slate-500">
          Aliases map to ordered provider chains, so you can switch providers without touching application code.
        </p>
      </Section>

      <Section title="Response headers">
        <Table head={['Header', 'Meaning']} rows={responseHeaders} mono={0} />
      </Section>

      <Section title="Request headers">
        <Table head={['Header', 'Effect']} rows={requestHeaders} mono={0} />
      </Section>

      <Section title="Errors">
        <p className="mb-3 text-sm text-slate-600 dark:text-slate-400">
          Errors use the OpenAI envelope <code className="font-mono">{'{"error": {"message", "type", "code"}}'}</code>, so SDK
          error handling and retries work unchanged.
        </p>
        <Table head={['Status', 'Code', 'When']} rows={errors} mono={1} />
      </Section>
    </div>
  )
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  return (
    <section className="mt-10">
      <h2 className="mb-3 text-xl font-semibold tracking-tight">{title}</h2>
      {children}
    </section>
  )
}

function Table({ head, rows, mono }: { head: string[]; rows: string[][]; mono: number }) {
  return (
    <Card className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead className="border-b border-slate-100 text-xs text-slate-500 uppercase dark:border-slate-800">
          <tr>
            {head.map((h) => (
              <th key={h} scope="col" className="px-4 py-3 font-semibold">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-slate-100 dark:divide-slate-800">
          {rows.map((row) => (
            <tr key={row.join('|')}>
              {row.map((cell, i) => (
                <td key={i} className={cn('px-4 py-3 align-top', i === mono && 'font-mono text-xs whitespace-nowrap')}>
                  {cell}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  )
}
