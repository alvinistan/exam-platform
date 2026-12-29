import { queryOptions } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** The ways to sign in that work on this server now (identity-service GET /api/auth/options, ADR-024). */
export interface SignInOptions {
  google: boolean;
  apple: boolean;
  password: boolean;
}

export const signInOptionsQuery = queryOptions({
  queryKey: ['sign-in-options'],
  queryFn: () => apiFetch<SignInOptions>('/auth/options'),
  staleTime: 5 * 60_000,
  retry: 1,
  retryDelay: 300,
});

/** What is offered while the answer isn't known: the way that has always been there. */
export const defaultSignInOptions: SignInOptions = { google: true, apple: false, password: false };

const post = <T>(path: string, json: unknown) =>
  apiFetch<T>(`/auth/password/${path}`, { method: 'POST', json, headers: { 'X-Requested-With': 'fetch' } });

export interface Registration {
  email: string;
  displayName: string;
  ageConfirmed: boolean;
  returnTo: string;
}

/** What a link from an email is for. */
export interface PasswordLink {
  purpose: 'REGISTER' | 'PASSWORD';
  email: string;
}

export const register = (input: Registration): Promise<void> => post('register', input);
export const forgotPassword = (email: string): Promise<void> => post('forgot', { email });
export const checkPasswordLink = (code: string) => post<PasswordLink>('check', { code });
export const setPassword = (code: string, password: string) => post<{ returnTo: string }>('set', { code, password });
export const signInWithPassword = (input: { email: string; password: string }): Promise<void> => post('login', input);
