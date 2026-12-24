import { Area, AreaChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

export type Series = { key: string; label: string; color: string }

type Props = {
  data: Record<string, number | string | null>[]
  series: Series[]
  xKey: string
  range: '1h' | '24h' | '7d'
  valueFormatter?: (v: number) => string
  ariaLabel: string
}

function tickLabel(iso: string, range: Props['range']) {
  const d = new Date(iso)
  if (range === '7d') return d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short' })
  return d.toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' })
}

/** Area chart for request and cost trends: gradient fills, muted grid, card-style tooltip, both themes. */
export function TimeSeriesChart({ data, series, xKey, range, valueFormatter, ariaLabel }: Props) {
  const fmt = valueFormatter ?? ((v: number) => new Intl.NumberFormat('en-IN', { notation: 'compact' }).format(v))
  return (
    <div className="w-full">
      <div className="mb-3 flex flex-wrap gap-4 px-1" aria-hidden>
        {series.map((s) => (
          <span key={s.key} className="inline-flex items-center gap-2 text-xs font-medium text-zinc-600 dark:text-zinc-400">
            <span className="size-2.5 rounded-full ring-2 ring-white dark:ring-zinc-900" style={{ backgroundColor: s.color }} />
            {s.label}
          </span>
        ))}
      </div>
      <div role="img" aria-label={ariaLabel} className="h-60 w-full">
        <ResponsiveContainer width="100%" height="100%">
          <AreaChart data={data} margin={{ top: 4, right: 8, bottom: 0, left: 0 }}>
            <defs>
              {series.map((s) => (
                <linearGradient key={s.key} id={`fill-${s.key}`} x1="0" y1="0" x2="0" y2="1">
                  <stop offset="0%" stopColor={s.color} stopOpacity={0.28} />
                  <stop offset="100%" stopColor={s.color} stopOpacity={0} />
                </linearGradient>
              ))}
            </defs>
            <CartesianGrid strokeDasharray="4 4" stroke="currentColor" className="text-zinc-200/80 dark:text-zinc-800" vertical={false} />
            <XAxis
              dataKey={xKey}
              tickFormatter={(v: string) => tickLabel(v, range)}
              tick={{ fontSize: 11, fill: 'var(--color-zinc-500)' }}
              tickLine={false}
              axisLine={false}
              minTickGap={32}
              tickMargin={8}
            />
            <YAxis tick={{ fontSize: 11, fill: 'var(--color-zinc-500)' }} tickLine={false} axisLine={false} width={52} tickFormatter={(v: number) => fmt(v)} />
            <Tooltip
              cursor={{ stroke: '#a1a1aa', strokeDasharray: '3 3', strokeOpacity: 0.6 }}
              content={(p) => (
                <ChartTooltip
                  active={p.active}
                  label={p.label}
                  payload={(p.payload ?? []).map((e) => ({ key: String(e.dataKey), name: String(e.name), value: Number(e.value), color: String(e.color) }))}
                  fmt={fmt}
                  series={series}
                />
              )}
            />
            {series.map((s, i) => (
              <Area
                key={s.key}
                type="monotone"
                dataKey={s.key}
                name={s.label}
                stroke={s.color}
                strokeWidth={2}
                fill={`url(#fill-${s.key})`}
                activeDot={{ r: 4, strokeWidth: 2, stroke: '#fff' }}
                animationDuration={900}
                animationBegin={i * 120}
                animationEasing="ease-out"
              />
            ))}
          </AreaChart>
        </ResponsiveContainer>
      </div>
    </div>
  )
}

type TipEntry = { key: string; name: string; value: number; color: string }

function ChartTooltip({
  active,
  payload,
  label,
  fmt,
  series,
}: {
  active?: boolean
  payload: TipEntry[]
  label?: unknown
  fmt: (v: number) => string
  series: Series[]
}) {
  if (!active || payload.length === 0) return null
  return (
    <div className="min-w-40 rounded-lg border border-zinc-200 bg-white/95 px-3 py-2 text-xs shadow-lift backdrop-blur dark:border-zinc-700 dark:bg-zinc-900/95">
      <p className="mb-1.5 font-medium text-zinc-500 dark:text-zinc-400">{new Date(String(label)).toLocaleString('en-IN', { dateStyle: 'medium', timeStyle: 'short' })}</p>
      {payload.map((p) => {
        const color = series.find((s) => s.key === p.key)?.color ?? p.color
        return (
          <div key={p.key} className="flex items-center justify-between gap-4 py-0.5">
            <span className="inline-flex items-center gap-2 text-zinc-600 dark:text-zinc-300">
              <span className="size-2 rounded-full" style={{ backgroundColor: color }} />
              {p.name}
            </span>
            <span className="font-semibold tabular-nums text-zinc-900 dark:text-zinc-100">{fmt(p.value)}</span>
          </div>
        )
      })}
    </div>
  )
}
