import type { ReactNode } from 'react';
import { Link } from 'react-router';

export interface Crumb {
  label: ReactNode;
  /** Where the crumb leads; without it the crumb is plain text. */
  to?: string | undefined;
  key?: string | undefined;
}

/**
 * The trail above a page's title. Each crumb is its own list item, so a link is never inside a run of plain text
 * (WCAG 1.4.1: links must not be told apart by colour alone). The last crumb, when not a link, is the current page.
 */
export function Breadcrumbs({ items }: { items: Crumb[] }) {
  return (
    <nav aria-label="Breadcrumb">
      <ol className="flex flex-wrap items-center gap-1 text-sm text-muted">
        {items.map((c, i) => {
          const last = i === items.length - 1;
          return (
            <li key={c.key ?? i} className="flex items-center gap-1">
              {c.to ? <Link to={c.to}>{c.label}</Link> : <span aria-current={last ? 'page' : undefined}>{c.label}</span>}
              {!last && <span aria-hidden="true"> / </span>}
            </li>
          );
        })}
      </ol>
    </nav>
  );
}
