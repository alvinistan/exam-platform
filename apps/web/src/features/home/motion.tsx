import { useEffect, useLayoutEffect, useRef, useState, type ReactNode } from 'react';
import { cn } from '@/lib/cn';

const canMove = () =>
  typeof IntersectionObserver !== 'undefined' &&
  typeof window.matchMedia === 'function' &&
  !window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/**
 * Slides its content in when it is scrolled to. What is on screen already, and everything for people who asked for less
 * motion, is simply there. The styles are in styles/index.css ([data-reveal]).
 */
export function Reveal({ children, className, order = 0 }: { children: ReactNode; className?: string; order?: number }) {
  const ref = useRef<HTMLDivElement>(null);
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el || !canMove() || el.getBoundingClientRect().top < window.innerHeight) return;
    el.dataset.reveal = 'wait';
    const seen = new IntersectionObserver(
      (entries) => {
        if (!entries.some((e) => e.isIntersecting)) return;
        el.dataset.reveal = 'in';
        seen.disconnect();
      },
      { rootMargin: '0px 0px -8% 0px' },
    );
    seen.observe(el);
    return () => seen.disconnect();
  }, []);
  return (
    <div ref={ref} className={cn('h-full', className)} style={{ transitionDelay: `${order * 80}ms` }}>
      {children}
    </div>
  );
}

/** A number that counts up once it is on screen. Screen readers get the final number only. */
export function CountUp({ value, from = 0, suffix = '' }: { value: number; from?: number; suffix?: string }) {
  const ref = useRef<HTMLSpanElement>(null);
  const [shown, setShown] = useState(value);
  useEffect(() => {
    const el = ref.current;
    if (!el || !canMove() || value <= from) return;
    let frame = 0;
    const seen = new IntersectionObserver((entries) => {
      if (!entries.some((e) => e.isIntersecting)) return;
      seen.disconnect();
      const start = performance.now();
      const step = (now: number) => {
        const t = Math.min(1, (now - start) / 1200);
        setShown(Math.round(from + (value - from) * (1 - (1 - t) ** 3)));
        if (t < 1) frame = requestAnimationFrame(step);
      };
      frame = requestAnimationFrame(step);
    });
    seen.observe(el);
    return () => {
      seen.disconnect();
      cancelAnimationFrame(frame);
      setShown(value);
    };
  }, [value, from]);
  return (
    <span ref={ref} className="tabular-nums">
      <span className="sr-only">
        {value}
        {suffix}
      </span>
      <span aria-hidden="true">
        {shown}
        {suffix}
      </span>
    </span>
  );
}
