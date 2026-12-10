import { Check, Copy } from 'lucide-react'
import { useEffect, useRef, useState } from 'react'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/cn'

export function CopyButton({ value, label = 'Copy', className }: { value: string; label?: string; className?: string }) {
  const [copied, setCopied] = useState(false)
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined)
  useEffect(() => () => clearTimeout(timer.current), [])
  return (
    <Button
      type="button"
      variant="secondary"
      size="sm"
      aria-label={copied ? 'Copied' : label}
      className={cn(copied && 'border-emerald-300 text-emerald-700 dark:border-emerald-500/40 dark:text-emerald-300', className)}
      onClick={async () => {
        try {
          await navigator.clipboard.writeText(value)
          setCopied(true)
          clearTimeout(timer.current)
          timer.current = setTimeout(() => setCopied(false), 1500)
        } catch {
          // Clipboard can be blocked (insecure context); the value is still selectable.
        }
      }}
    >
      <span className="relative grid size-4 place-items-center" aria-hidden>
        {copied ? <Check key="c" className="size-4 animate-scale-in text-emerald-600 dark:text-emerald-400" /> : <Copy key="p" className="size-4 animate-scale-in" />}
      </span>
      {copied ? 'Copied' : label}
    </Button>
  )
}
