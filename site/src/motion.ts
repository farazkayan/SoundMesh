import { useEffect } from 'react';

const reduced = () => window.matchMedia('(prefers-reduced-motion: reduce)').matches;

/**
 * Marks each `[data-enter]` element with `data-in` the first time it is on
 * screen; CSS does the rest. Hidden starting states only apply while the root
 * has `data-motion`, so without motion everything is simply in place.
 */
export function useEntrances() {
  useEffect(() => {
    const root = document.documentElement;
    if (reduced() || !('IntersectionObserver' in window)) return;
    root.dataset.motion = '';
    const observer = new IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (!entry.isIntersecting) continue;
          (entry.target as HTMLElement).dataset.in = '';
          observer.unobserve(entry.target);
        }
      },
      { rootMargin: '0px 0px -18% 0px', threshold: 0.05 },
    );
    document.querySelectorAll('[data-enter]').forEach((element) => observer.observe(element));

    // If the visitor turns motion off while reading, show everything at once.
    const query = window.matchMedia('(prefers-reduced-motion: reduce)');
    const settle = () => {
      if (query.matches) delete root.dataset.motion;
    };
    query.addEventListener('change', settle);
    return () => {
      observer.disconnect();
      query.removeEventListener('change', settle);
      delete root.dataset.motion;
    };
  }, []);
}
