import { useEffect } from 'react';
import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { applyTheme, cachedAppearance, DEFAULT_APPEARANCE, rememberAppearance, type Appearance } from './theme';

export const appearanceKey = ['appearance'] as const;

export const useAppearanceQuery = () =>
  useQuery({
    queryKey: appearanceKey,
    queryFn: ({ signal }) => apiFetch<Appearance>('/appearance', { signal }),
    // the logo's link lasts at least ten minutes
    staleTime: 5 * 60_000,
    retry: 1,
  });

/** The site's appearance; until it arrives, the last one seen here, else the defaults. */
export function useAppearance(): Appearance {
  const { data } = useAppearanceQuery();
  return data ?? cachedAppearance() ?? DEFAULT_APPEARANCE;
}

/** Called once, by the site's frame: keeps the page's colours, shapes and widths in step with the saved appearance. */
export function useApplyAppearance(): void {
  const { data } = useAppearanceQuery();
  useEffect(() => {
    if (!data) return;
    applyTheme(data);
    rememberAppearance(data);
  }, [data]);
}

export type AppearanceInput = Omit<Appearance, 'logoUrl' | 'version'>;

export const saveAppearance = (input: AppearanceInput, version: number) =>
  apiFetch<Appearance>('/admin/catalog/appearance', { method: 'PUT', json: input, headers: { 'If-Match': `"${version}"` } });
