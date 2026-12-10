import { Area, AreaChart, CartesianGrid, Legend, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'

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
  if (range === '7d') return d.toLocaleDateString('en-IN', { day: 'numeric', month: 'short', hour: '2-digit' })
  return d.toLocaleTimeString('en-IN', { hour: '2-digit', minute: '2-digit' })
}

/** Stacked-free area chart used for request and cost trends. */
export function TimeSeriesChart({ data, series, xKey, range, valueFormatter, ariaLabel }: Props) {
  const fmt = valueFormatter ?? ((v: number) => String(v))
  return (
    <div role="img" aria-label={ariaLabel} className="h-64 w-full">
      <ResponsiveContainer width="100%" height="100%">
        <AreaChart data={data} margin={{ top: 8, right: 12, bottom: 0, left: 0 }}>
          <defs>
            {series.map((s) => (
              <linearGradient key={s.key} id={`fill-${s.key}`} x1="0" y1="0" x2="0" y2="1">
                <stop offset="5%" stopColor={s.color} stopOpacity={0.3} />
                <stop offset="95%" stopColor={s.color} stopOpacity={0} />
              </linearGradient>
            ))}
          </defs>
          <CartesianGrid strokeDasharray="3 3" stroke="currentColor" className="text-slate-200 dark:text-slate-800" vertical={false} />
          <XAxis
            dataKey={xKey}
            tickFormatter={(v: string) => tickLabel(v, range)}
            tick={{ fontSize: 12, fill: '#64748b' }}
            tickLine={false}
            axisLine={false}
            minTickGap={24}
          />
          <YAxis tick={{ fontSize: 12, fill: '#64748b' }} tickLine={false} axisLine={false} width={56} tickFormatter={(v: number) => fmt(v)} />
          <Tooltip
            labelFormatter={(v) => new Date(String(v)).toLocaleString('en-IN')}
            formatter={(value, name) => [fmt(Number(value)), String(name)]}
            contentStyle={{ borderRadius: 8, fontSize: 12 }}
          />
          <Legend wrapperStyle={{ fontSize: 12 }} />
          {series.map((s) => (
            <Area
              key={s.key}
              type="monotone"
              dataKey={s.key}
              name={s.label}
              stroke={s.color}
              strokeWidth={2}
              fill={`url(#fill-${s.key})`}
              isAnimationActive={false}
            />
          ))}
        </AreaChart>
      </ResponsiveContainer>
    </div>
  )
}
