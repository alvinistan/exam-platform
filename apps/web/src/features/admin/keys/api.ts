import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/identity-service.yaml → SignInSettings and subscription-service.yaml → PaymentSettings (ADR-024). */
export type Source = 'SAVED' | 'ENVIRONMENT' | 'NONE';

export interface SettingState {
  enabled: boolean;
  source: Source;
  /** The secret's last four characters, empty where even those say too much, null when nothing is saved. */
  secretHint: string | null;
  /** false: the encryption key changed and the secret has to be entered again. */
  secretReadable: boolean;
  updatedAt: string | null;
  version: number;
}

export interface SignInSettings {
  google: { state: SettingState; clientId: string; redirectUri: string };
  apple: { state: SettingState; servicesId: string; teamId: string; keyId: string; redirectUri: string; domain: string };
  email: { state: SettingState; host: string; port: number; username: string; fromAddress: string; fromName: string };
  savedIgnored: boolean;
}

export interface PaymentSettings {
  version: number;
  provider: 'PAYHERE' | 'TEST' | 'NONE';
  source: Source;
  enabled: boolean;
  sandbox: boolean;
  merchantId: string;
  merchantSecretHint: string | null;
  appId: string;
  appSecretHint: string | null;
  secretReadable: boolean;
  savedAt: string | null;
  domain: string;
  notifyUrl: string;
  sandboxBlocked: string | null;
  liveBlocked: string | null;
  savedIgnored: boolean;
}

export type SignInProvider = 'google' | 'apple' | 'email';

export const signInSettingsKey = ['admin', 'sign-in-settings'];
export const paymentSettingsKey = ['admin', 'payment-settings'];

export const getSignInSettings = () => apiFetch<SignInSettings>('/admin/auth/settings');
export const saveSignInSettings = (provider: SignInProvider, json: Record<string, unknown>) =>
  apiFetch<SignInSettings>(`/admin/auth/settings/${provider}`, { method: 'PUT', json });
export const removeSignInSettings = (provider: SignInProvider) =>
  apiFetch<SignInSettings>(`/admin/auth/settings/${provider}`, { method: 'DELETE' });
export const sendTestMail = () => apiFetch<{ sentTo: string }>('/admin/auth/settings/email/test', { method: 'POST' });

export const getPaymentSettings = () => apiFetch<PaymentSettings>('/admin/billing/payment-settings');
export const savePaymentSettings = (json: Record<string, unknown>) =>
  apiFetch<PaymentSettings>('/admin/billing/payment-settings', { method: 'PUT', json });
export const removePaymentSettings = () => apiFetch<PaymentSettings>('/admin/billing/payment-settings', { method: 'DELETE' });
