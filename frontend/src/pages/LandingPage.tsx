import { ArrowRight, BadgeIndianRupee, Fingerprint, PlugZap, ServerCrash, ShieldCheck, Zap } from 'lucide-react'
import { Link } from 'react-router'
import { buttonVariants } from '@/components/ui/button-variants'
import { Card } from '@/components/ui/primitives'
import { cn } from '@/lib/cn'

const problems = [
  {
    icon: BadgeIndianRupee,
    title: 'Bills that keep growing',
    body: 'Support bots answer the same questions all day, and every repeat is a paid LLM call.',
    fix: 'Exact and semantic caching, with a guard that refuses unsafe matches.',
  },
  {
    icon: Fingerprint,
    title: 'Personal data leaving the company',
    body: 'Users paste Aadhaar, PAN, phone numbers and UPI IDs into prompts that go to a third-party model.',
    fix: 'Masked before the call, restored in the reply. The provider never sees them.',
  },
  {
    icon: ServerCrash,
    title: 'Provider outages',
    body: 'When one provider returns 503s or rate limits, the AI feature goes down with it.',
    fix: 'Automatic fallback with circuit breakers. Per-team budgets and rate limits.',
  },
]

const pipeline = [
  'Authenticate key',
  'Rate limit',
  'Mask PII',
  'Cache lookup',
  'Reserve budget',
  'Route + fallback',
  'Restore PII',
  'Log + metrics',
]

const snippet = `from openai import OpenAI

client = OpenAI(
    base_url="https://<your-prahari-host>/v1",   # the only change
    api_key="pk_live_...",                       # a Prahari key
)

client.chat.completions.create(
    model="prahari/fast",
    messages=[{"role": "user", "content": "How do I reset my password?"}],
)`

export function LandingPage() {
  return (
    <div>
      <section className="mx-auto max-w-6xl px-4 pt-16 pb-12 sm:px-6 sm:pt-24">
        <div className="max-w-3xl">
          <p className="inline-flex items-center gap-2 rounded-full bg-brand-50 px-3 py-1 text-sm font-medium text-brand-700 dark:bg-brand-900/40 dark:text-brand-300">
            <ShieldCheck className="size-4" aria-hidden /> Open-source LLM gateway
          </p>
          <h1 className="mt-5 text-4xl font-semibold tracking-tight sm:text-6xl">
            The guard between your app and the LLM.
          </h1>
          <p className="mt-5 text-lg text-slate-600 dark:text-slate-300">
            Prahari AI cuts AI bills, stops personal-data leaks and survives provider outages. It speaks the OpenAI API,
            so teams change one line, the base URL, and every call is protected.
          </p>
          <div className="mt-8 flex flex-wrap gap-3">
            <Link to="/demo" className={buttonVariants({ size: 'lg' })}>
              Run the live demo <ArrowRight className="size-4" aria-hidden />
            </Link>
            <Link to="/login?demo=1" className={buttonVariants({ size: 'lg', variant: 'secondary' })}>
              Open the dashboard
            </Link>
          </div>
        </div>
      </section>

      <section className="mx-auto grid max-w-6xl gap-4 px-4 pb-16 sm:px-6 md:grid-cols-3" aria-label="Problems solved">
        {problems.map(({ icon: Icon, title, body, fix }) => (
          <Card key={title} className="p-6">
            <Icon className="size-6 text-brand-600 dark:text-brand-400" aria-hidden />
            <h2 className="mt-4 font-semibold">{title}</h2>
            <p className="mt-2 text-sm text-slate-600 dark:text-slate-400">{body}</p>
            <p className="mt-4 border-t border-slate-100 pt-4 text-sm font-medium dark:border-slate-800">{fix}</p>
          </Card>
        ))}
      </section>

      <section className="border-y border-slate-200 bg-white py-16 dark:border-slate-800 dark:bg-slate-900">
        <div className="mx-auto grid max-w-6xl gap-10 px-4 sm:px-6 lg:grid-cols-2">
          <div>
            <PlugZap className="size-6 text-brand-600 dark:text-brand-400" aria-hidden />
            <h2 className="mt-4 text-2xl font-semibold tracking-tight">One-line integration</h2>
            <p className="mt-3 text-slate-600 dark:text-slate-400">
              Works with the official OpenAI SDKs in Python, Node and Java, LangChain, and plain HTTP. Streaming, usage
              reporting and error shapes are unchanged, so existing retry logic keeps working.
            </p>
            <h3 className="mt-8 font-semibold">Every request runs the same pipeline</h3>
            <ol className="mt-4 flex flex-wrap items-center gap-2 text-sm">
              {pipeline.map((step, i) => (
                <li key={step} className="flex items-center gap-2">
                  <span className="rounded-md bg-slate-100 px-2.5 py-1 font-medium dark:bg-slate-800">
                    {i + 1}. {step}
                  </span>
                  {i < pipeline.length - 1 && <ArrowRight className="size-3 text-slate-400" aria-hidden />}
                </li>
              ))}
            </ol>
          </div>
          <pre className="overflow-x-auto rounded-xl bg-slate-950 p-5 text-sm leading-relaxed text-slate-100">
            <code>{snippet}</code>
          </pre>
        </div>
      </section>

      <section className="mx-auto max-w-6xl px-4 py-16 sm:px-6">
        <div className="grid gap-6 md:grid-cols-3">
          {[
            ['Safe semantic cache', 'A cache hit needs similar wording and identical amounts, names, dates and IDs. "₹500 to Ravi" never answers "₹5000 to Ravi".'],
            ['Indian PII with checksums', 'Aadhaar is checked with Verhoeff and cards with Luhn, so random numbers are not flagged. Values are restored even mid-stream.'],
            ['Budgets that cannot overspend', 'Cost is reserved before each call and settled after, with one atomic SQL update, like a card authorization hold.'],
          ].map(([title, body]) => (
            <div key={title}>
              <Zap className="size-5 text-brand-600 dark:text-brand-400" aria-hidden />
              <h3 className="mt-3 font-semibold">{title}</h3>
              <p className="mt-2 text-sm text-slate-600 dark:text-slate-400">{body}</p>
            </div>
          ))}
        </div>
        <div className="mt-12 flex justify-center">
          <Link to="/demo" className={cn(buttonVariants({ size: 'lg' }))}>
            See it working <ArrowRight className="size-4" aria-hidden />
          </Link>
        </div>
      </section>
    </div>
  )
}
