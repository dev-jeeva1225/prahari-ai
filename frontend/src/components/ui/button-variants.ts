import { cva } from 'class-variance-authority'

export const buttonVariants = cva(
  [
    'relative inline-flex cursor-pointer select-none items-center justify-center gap-2 whitespace-nowrap rounded-lg text-sm font-medium',
    'transition-[background-color,border-color,color,box-shadow,transform] duration-150 ease-out',
    'active:scale-[0.97] disabled:pointer-events-none disabled:opacity-50',
    '[&_svg]:shrink-0 [&_svg]:transition-transform',
  ].join(' '),
  {
    variants: {
      variant: {
        primary: [
          'bg-brand-600 text-white shadow-sm shadow-brand-900/20',
          'bg-[linear-gradient(180deg,rgb(255_255_255/0.12),transparent)]',
          'hover:bg-brand-700 hover:shadow-md hover:shadow-brand-600/25',
          'dark:bg-brand-500 dark:text-zinc-950 dark:hover:bg-brand-400',
        ].join(' '),
        secondary: [
          'border border-zinc-200 bg-white text-zinc-900 shadow-sm',
          'hover:border-zinc-300 hover:bg-zinc-50',
          'dark:border-zinc-800 dark:bg-zinc-900 dark:text-zinc-100 dark:hover:border-zinc-700 dark:hover:bg-zinc-800',
        ].join(' '),
        ghost: 'text-zinc-600 hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-400 dark:hover:bg-zinc-800/70 dark:hover:text-white',
        danger: 'bg-rose-600 text-white shadow-sm hover:bg-rose-700 hover:shadow-md hover:shadow-rose-600/25',
      },
      size: {
        sm: 'h-8 px-3 text-[13px]',
        md: 'h-10 px-4',
        lg: 'h-12 px-6 text-base',
        icon: 'size-9',
      },
    },
    defaultVariants: { variant: 'primary', size: 'md' },
  },
)
