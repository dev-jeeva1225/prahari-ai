import { Hash, Sparkles } from 'lucide-react'
import { useEffect, useState, type ReactNode } from 'react'
import { shortcutLabel, useAskAi } from '@/components/ask/askAiContext'
import { CodeBlock } from '@/components/landing/CodeBlock'
import { Card } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'

type Lang = 'curl' | 'python' | 'node' | 'java'

function snippets(base: string): Record<Lang, string> {
  return {
    curl: `curl ${base}/chat/completions \\
  -H "Authorization: Bearer $PRAHARI_API_KEY" \\
  -H "Content-Type: application/json" \\
  -d '{
    "model": "prahari/smart",
    "messages": [{"role": "user", "content": "How do I reset my password?"}]
  }' -i`,
    python: `from openai import OpenAI

client = OpenAI(base_url="${base}", api_key="pk_live_...")

response = client.chat.completions.create(
    model="prahari/smart",
    messages=[{"role": "user", "content": "How do I reset my password?"}],
)
print(response.choices[0].message.content)

# Streaming works the same way
for chunk in client.chat.completions.create(
    model="prahari/smart", stream=True,
    messages=[{"role": "user", "content": "Explain UPI in one line"}],
):
    print(chunk.choices[0].delta.content or "", end="") if chunk.choices else None`,
    node: `import OpenAI from "openai";

const client = new OpenAI({ baseURL: "${base}", apiKey: process.env.PRAHARI_API_KEY });

const { data, response } = await client.chat.completions
  .create({
    model: "prahari/smart",
    messages: [{ role: "user", content: "How do I reset my password?" }],
  })
  .withResponse();

console.log(data.choices[0].message.content);
console.log("cache:", response.headers.get("x-prahari-cache"));`,
    java: `import java.net.URI;
import java.net.http.*;

var body = """
    {"model": "prahari/smart",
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
  ['x-prahari-output-guard', 'Present when the policy’s output guard changed the answer: mask=N or replace=N. Not sent on streams.'],
  ['x-prahari-redaction-types', 'Masked types and counts, never the values, e.g. AADHAAR=1,PAN=1.'],
  ['x-prahari-cost-inr', 'Cost of this call at list price, in rupees (non-streaming responses).'],
  ['x-prahari-fallbacks', 'Present when one or more providers failed or were skipped before success.'],
]

const requestHeaders: [string, string][] = [
  ['x-prahari-cache-control: no-store', 'Skip the cache for this request (no read, no write).'],
  ['x-prahari-pii-mode: redact | block', 'Make PII handling stricter for this request. It can never be looser than the key\'s policy.'],
]

const errors: [string, string, string][] = [
  ['400', 'invalid_request', 'The body is not valid JSON, has no messages, or uses an unsupported parameter such as n > 1. The param field names it.'],
  ['401', 'invalid_api_key', 'Missing, malformed, revoked or expired key. Checked before the body is read.'],
  ['403', 'pii_blocked', 'The key\'s policy is BLOCK and the request contains personal data. The response lists the types, never the values.'],
  ['403', 'model_not_allowed', 'The key\'s policy does not allow this model alias.'],
  ['404', 'model_not_found', 'Unknown model alias. The message lists the available ones.'],
  ['413', 'request_too_large', 'The body is larger than 1 MB. It is rejected before it is read in full.'],
  ['429', 'rate_limit_exceeded', 'Request or token rate limit hit. Honour the Retry-After header (seconds).'],
  ['429', 'insufficient_quota', 'The key\'s daily or monthly ₹ budget is used up.'],
  ['503', 'all_providers_failed', 'Every provider in the alias\'s fallback chain failed or has an open circuit. Retry after the Retry-After header.'],
  ['503', 'pii_detector_unavailable', 'The key\'s policy masks person names and the name model is not ready (still loading after a restart, off or failed). Nothing was sent upstream. Retry after the Retry-After header.'],
  ['502', 'all_providers_failed', 'Every provider rejected the gateway\'s own key or model name. A configuration problem; retrying will not help.'],
]

const aliases: [string, string][] = [
  ['prahari/smart', 'Real models: Groq, then Gemini if Groq fails. Use this in your app.'],
  ['prahari/fast', 'Simulated providers only, for the live demo: free and predictable, never a real model.'],
]

const toc = [
  { id: 'quickstart', label: 'Quickstart' },
  { id: 'aliases', label: 'Model aliases' },
  { id: 'response-headers', label: 'Response headers' },
  { id: 'request-headers', label: 'Request headers' },
  { id: 'errors', label: 'Errors' },
]

const langLabel: Record<Lang, string> = { python: 'Python', node: 'Node.js', java: 'Java', curl: 'curl' }

/** Highlights the section nearest the top of the viewport. */
function useActiveSection(ids: string[]): string {
  const [active, setActive] = useState(ids[0] ?? '')
  useEffect(() => {
    if (typeof IntersectionObserver === 'undefined') return
    const observer = new IntersectionObserver(
      (entries) => {
        const visible = entries.filter((e) => e.isIntersecting).sort((a, b) => a.boundingClientRect.top - b.boundingClientRect.top)
        if (visible[0]) setActive(visible[0].target.id)
      },
      { rootMargin: '-80px 0px -60% 0px' },
    )
    ids.forEach((id) => {
      const el = document.getElementById(id)
      if (el) observer.observe(el)
    })
    return () => observer.disconnect()
  }, [ids])
  return active
}

const tocIds = toc.map((t) => t.id)

export function DocsPage() {
  const base = `${window.location.origin}/v1`
  const code = snippets(base)
  const tabs = (['python', 'node', 'java', 'curl'] as const).map((l) => ({ id: l, label: langLabel[l], code: code[l] }))
  const active = useActiveSection(tocIds)

  return (
    <div className="mx-auto grid max-w-7xl gap-10 px-4 py-12 sm:px-6 sm:py-16 lg:grid-cols-[13rem_minmax(0,1fr)] lg:px-8 xl:gap-16">
      <aside className="hidden lg:block">
        <nav aria-label="On this page" className="sticky top-24">
          <p className="mb-3 text-xs font-semibold tracking-wide text-zinc-500 uppercase">On this page</p>
          <ul className="space-y-0.5 border-l border-zinc-200 dark:border-zinc-800">
            {toc.map((t) => (
              <li key={t.id}>
                <a
                  href={`#${t.id}`}
                  aria-current={active === t.id ? 'location' : undefined}
                  className={cn(
                    '-ml-px block border-l-2 py-1.5 pl-4 text-sm transition-colors',
                    active === t.id
                      ? 'border-brand-500 font-medium text-brand-700 dark:text-brand-300'
                      : 'border-transparent text-zinc-500 hover:border-zinc-300 hover:text-zinc-900 dark:hover:border-zinc-600 dark:hover:text-zinc-100',
                  )}
                >
                  {t.label}
                </a>
              </li>
            ))}
          </ul>
        </nav>
      </aside>

      <article className="min-w-0 max-w-3xl">
        <p className="label-mono animate-in text-brand-700 dark:text-brand-300">Docs</p>
        <AskCallout />
        <h1 id="quickstart" className="mt-12 scroll-mt-24 font-display text-4xl tracking-tight sm:text-5xl">
          Quickstart
        </h1>
        <p className="mt-3 leading-relaxed text-zinc-600 dark:text-zinc-400">
          Prahari implements the OpenAI chat completions API. Keep your SDK and change two settings: the base URL and the API
          key. Create keys in the dashboard under API keys.
        </p>

        <ol className="mt-6 grid gap-3 sm:grid-cols-3">
          {['Create a key in the dashboard', 'Point base_url at Prahari', 'Use a prahari/* model alias'].map((step, i) => (
            <li key={step} className="flex items-center gap-3 rounded-xl border border-zinc-200 bg-white px-4 py-3 text-sm dark:border-zinc-800 dark:bg-zinc-900/60">
              <span className="grid size-6 shrink-0 place-items-center rounded-full bg-brand-50 text-xs font-semibold text-brand-700 ring-1 ring-brand-500/25 dark:bg-brand-500/10 dark:text-brand-300">
                {i + 1}
              </span>
              {step}
            </li>
          ))}
        </ol>

        <CodeBlock tabs={tabs} title="Language" className="mt-6" />

        <Section id="aliases" title="Model aliases">
          <Table head={['Alias', 'What it does']} rows={aliases} mono={0} />
          <p className="mt-3 text-sm text-zinc-500">
            Aliases map to ordered provider chains, so you can switch providers without touching application code.
          </p>
        </Section>

        <Section id="response-headers" title="Response headers">
          <Table head={['Header', 'Meaning']} rows={responseHeaders} mono={0} />
        </Section>

        <Section id="request-headers" title="Request headers">
          <Table head={['Header', 'Effect']} rows={requestHeaders} mono={0} />
        </Section>

        <Section id="errors" title="Errors">
          <p className="mb-4 text-sm leading-relaxed text-zinc-600 dark:text-zinc-400">
            Errors use the OpenAI envelope{' '}
            <code className="rounded bg-zinc-100 px-1.5 py-0.5 font-mono text-[13px] dark:bg-zinc-800">{'{"error": {"message", "type", "code"}}'}</code>, so
            SDK error handling and retries work unchanged.
          </p>
          <Table head={['Status', 'Code', 'When']} rows={errors} mono={1} status={0} />
        </Section>
      </article>
    </div>
  )
}

/** Points docs readers at Juno, which answers from these docs and the design notes. */
function AskCallout() {
  const ask = useAskAi()
  return (
    <button
      type="button"
      onClick={ask.open}
      className="group mt-4 flex w-full cursor-pointer items-center gap-3 rounded-xl border border-zinc-200 bg-white px-4 py-3 text-left transition-colors hover:border-brand-400 dark:border-zinc-800 dark:bg-zinc-900/60"
    >
      <span className="grid size-8 shrink-0 place-items-center rounded-lg bg-linear-to-br from-brand-500 to-accent-500 text-white">
        <Sparkles className="size-4" aria-hidden />
      </span>
      <span className="min-w-0 flex-1">
        <span className="block text-sm font-medium">Ask Juno about Prahari</span>
        <span className="block text-xs text-zinc-500">AI answers from these docs and the design notes, with every source linked.</span>
      </span>
      <kbd className="hidden rounded border border-zinc-200 bg-zinc-50 px-1.5 py-px font-sans text-[11px] text-zinc-500 sm:inline dark:border-zinc-700 dark:bg-zinc-800">
        {shortcutLabel()}
      </kbd>
    </button>
  )
}

function Section({ id, title, children }: { id: string; title: string; children: ReactNode }) {
  return (
    <section id={id} className="mt-14 scroll-mt-24">
      <h2 className="group mb-4 flex items-center gap-2 text-xl font-semibold tracking-tight">
        {title}
        <a
          href={`#${id}`}
          aria-label={`Link to ${title}`}
          className="text-zinc-300 opacity-0 transition-opacity group-hover:opacity-100 hover:text-brand-500 focus-visible:opacity-100 dark:text-zinc-600"
        >
          <Hash className="size-4" aria-hidden />
        </a>
      </h2>
      {children}
    </section>
  )
}

function statusTone(code: string): string {
  if (code.startsWith('5')) return 'bg-rose-50 text-rose-700 ring-rose-600/20 dark:bg-rose-500/10 dark:text-rose-300'
  if (code === '429') return 'bg-amber-50 text-amber-700 ring-amber-600/20 dark:bg-amber-500/10 dark:text-amber-300'
  return 'bg-zinc-100 text-zinc-700 ring-zinc-500/20 dark:bg-zinc-800 dark:text-zinc-300'
}

function Table({ head, rows, mono, status }: { head: string[]; rows: string[][]; mono: number; status?: number }) {
  return (
    <Card className="overflow-x-auto">
      <table className="w-full text-left text-sm">
        <thead className="border-b border-zinc-200 bg-zinc-50/80 text-xs text-zinc-500 uppercase dark:border-zinc-800 dark:bg-zinc-900">
          <tr>
            {head.map((h) => (
              <th key={h} scope="col" className="px-4 py-3 font-semibold tracking-wide">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody className="divide-y divide-zinc-100 dark:divide-zinc-800">
          {rows.map((row) => (
            <tr key={row.join('|')} className="transition-colors hover:bg-zinc-50 dark:hover:bg-zinc-800/40">
              {row.map((cell, i) => (
                <td key={i} className={cn('px-4 py-3 align-top leading-relaxed', i === mono && 'whitespace-nowrap')}>
                  {i === status ? (
                    <span className={cn('rounded-md px-1.5 py-0.5 font-mono text-xs font-semibold ring-1 ring-inset', statusTone(cell))}>{cell}</span>
                  ) : i === mono ? (
                    <code className="font-mono text-xs text-brand-700 dark:text-brand-300">{cell}</code>
                  ) : (
                    cell
                  )}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </Card>
  )
}
