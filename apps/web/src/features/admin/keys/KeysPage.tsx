import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Card, CheckboxField, ErrorState, SelectField, Skeleton, TextField } from '@/components/ui';
import { billingKeys } from '@/features/billing/api';
import { ApiError } from '@/lib/api/problem';
import { signInOptionsQuery } from '@/lib/auth/options';
import {
  getPaymentSettings,
  getSignInSettings,
  paymentSettingsKey,
  removePaymentSettings,
  removeSignInSettings,
  savePaymentSettings,
  saveSignInSettings,
  sendTestMail,
  signInSettingsKey,
  type PaymentSettings,
  type SettingState,
  type SignInProvider,
  type SignInSettings,
} from './api';
import { CopyLine, SecretBox, SettingForm, type Values } from './SettingForm';

/** Sign-in and payment keys (ADR-024): Google, Apple, the mail account for registration, and PayHere. */
export function KeysPage() {
  const signIn = useQuery({ queryKey: signInSettingsKey, queryFn: getSignInSettings });
  const payments = useQuery({ queryKey: paymentSettingsKey, queryFn: getPaymentSettings });
  const ignored = signIn.data?.savedIgnored || payments.data?.savedIgnored;
  return (
    <div className="flex flex-col gap-6">
      <title>Sign-in &amp; payment keys · Edubito</title>
      <div>
        <h1 className="text-2xl font-extrabold tracking-tight">Sign-in &amp; payment keys</h1>
        <p className="max-w-2xl text-muted">
          Enter the details you get from Google, Apple, your email provider and PayHere. Secrets are stored encrypted and never
          shown again. Changes work at once.
        </p>
      </div>
      {ignored && (
        <Alert tone="warning" title="The server is ignoring some of the details saved here">
          <p>
            It was started with <code>IDENTITY_IGNORE_SAVED_SETTINGS</code> or <code>PAYMENTS_IGNORE_SAVED_SETTINGS</code>. Set
            them to false and restart when the details are right.
          </p>
        </Alert>
      )}
      {signIn.isPending ? (
        <Loading />
      ) : signIn.isError ? (
        <Failed title="We couldn’t load the sign-in details" onRetry={() => void signIn.refetch()} />
      ) : (
        <SignInCards settings={signIn.data} />
      )}
      {payments.isPending ? (
        <Loading />
      ) : payments.isError ? (
        <Failed title="We couldn’t load the payment details" onRetry={() => void payments.refetch()} />
      ) : (
        <PayHereCard key={payments.data.version} settings={payments.data} />
      )}
    </div>
  );
}

const Loading = () => (
  <Card className="p-6">
    <Skeleton className="h-40" />
  </Card>
);

const Failed = (props: { title: string; onRetry: () => void }) => (
  <Card className="p-6">
    <ErrorState {...props} />
  </Card>
);

function stateBadge(s: SettingState) {
  if (s.source === 'NONE') return { on: false, label: 'Not set up' };
  if (s.source === 'ENVIRONMENT') return { on: true, label: 'On, from the server' };
  return s.enabled ? { on: true, label: 'On' } : { on: false, label: 'Off' };
}

function SignInCards({ settings }: { settings: SignInSettings }) {
  const queryClient = useQueryClient();
  const { google, apple, email } = settings;
  const onDone = (next: SignInSettings) => {
    queryClient.setQueryData(signInSettingsKey, next);
    void queryClient.invalidateQueries({ queryKey: signInOptionsQuery.queryKey });
  };
  const common = (provider: SignInProvider, state: SettingState) => ({
    badge: stateBadge(state),
    savedAt: state.updatedAt,
    unreadable: !state.secretReadable,
    onDone,
    save: (values: Values) =>
      saveSignInSettings(provider, {
        ...values,
        version: state.version,
        ...(provider === 'email' ? { port: Number(values['port']) || 0 } : {}),
      }),
    remove: state.source === 'SAVED' ? () => removeSignInSettings(provider) : undefined,
  });
  return (
    <>
      <SettingForm
        key={`google-${google.state.version}`}
        title="Google"
        intro={
          <p>
            In Google Cloud, open APIs &amp; Services → Credentials and create an OAuth client ID of the type “Web application”.
            Add the address below under “Authorized redirect URIs”.
          </p>
        }
        initial={{ clientId: google.clientId, clientSecret: '', enabled: on(google.state), check: true }}
        removeText="Students can’t continue with Google any more, unless the server has its own Google keys."
        {...common('google', google.state)}
      >
        {(f) => (
          <>
            <CopyLine label="Redirect address for Google" value={google.redirectUri} />
            <TextField label="Client ID" autoComplete="off" spellCheck={false} {...f.box('clientId')} />
            <SecretBox
              label="Client secret"
              help={google.state.source === 'ENVIRONMENT' ? 'Enter it to use the details here instead of the server’s.' : 'Shown by Google when you create the client.'}
              hint={google.state.secretHint}
              {...f.box('clientSecret')}
            />
            <CheckboxField label="Let people continue with Google" checked={f.on('enabled')} onChange={(e) => f.set('enabled', e.target.checked)} />
            <CheckBox who="Google" checked={f.on('check')} onChange={(v) => f.set('check', v)} />
          </>
        )}
      </SettingForm>

      <SettingForm
        key={`apple-${apple.state.version}`}
        title="Apple"
        intro={
          <p>
            Needs a paid Apple Developer account and a site on https. Create an App ID and a Services ID with “Sign in with Apple”,
            give the Services ID the two addresses below, then create a key for it and download the .p8 file.
          </p>
        }
        initial={{
          servicesId: apple.servicesId,
          teamId: apple.teamId,
          keyId: apple.keyId,
          privateKey: '',
          enabled: on(apple.state),
          check: true,
        }}
        removeText="Students can’t continue with Apple any more. Those who only use Apple can’t sign in until it is set up again."
        {...common('apple', apple.state)}
      >
        {(f) => (
          <>
            <CopyLine label="Domain for Apple" value={apple.domain} />
            <CopyLine label="Return address for Apple" value={apple.redirectUri} />
            <TextField label="Services ID" help="For example com.edubito.web." autoComplete="off" spellCheck={false} {...f.box('servicesId')} />
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label="Team ID" help="10 characters, under Membership." autoComplete="off" spellCheck={false} {...f.box('teamId')} />
              <TextField label="Key ID" help="10 characters, next to the key." autoComplete="off" spellCheck={false} {...f.box('keyId')} />
            </div>
            <SecretBox
              label="Private key (.p8 file)"
              help="Open the file as text and paste all of it, with the BEGIN and END lines."
              hint={apple.state.secretHint}
              lines={5}
              {...f.box('privateKey')}
            />
            <CheckboxField label="Let people continue with Apple" checked={f.on('enabled')} onChange={(e) => f.set('enabled', e.target.checked)} />
            <CheckBox who="Apple" checked={f.on('check')} onChange={(v) => f.set('check', v)} />
          </>
        )}
      </SettingForm>

      <SettingForm
        key={`email-${email.state.version}`}
        title="Registration by email"
        intro={
          <p>
            People register with their email address and a password. The site has to send them links, so it needs a mail account:
            your email provider’s SMTP details. Administrators and reviewers always use Google or Apple.
          </p>
        }
        initial={{
          host: email.host,
          port: String(email.port),
          username: email.username,
          password: '',
          fromAddress: email.fromAddress,
          fromName: email.fromName,
          enabled: on(email.state),
        }}
        removeText="Nobody can register or sign in with an email address and password until a mail account is set up again."
        extra={email.state.source === 'SAVED' && email.state.secretReadable ? <TestMail /> : null}
        {...common('email', email.state)}
      >
        {(f) => (
          <>
            <Alert tone="info" title="Decide about students under 16 before you switch this on">
              <p>The form asks people to say they are 16 or over. Google and Apple sign-in don’t ask.</p>
            </Alert>
            <div className="grid gap-4 sm:grid-cols-[minmax(0,1fr)_8rem]">
              <TextField label="Mail server" help="For example smtp.example.com." autoComplete="off" spellCheck={false} {...f.box('host')} />
              <TextField label="Port" help="Usually 587." inputMode="numeric" autoComplete="off" {...f.box('port')} />
            </div>
            <TextField label="User name" autoComplete="off" spellCheck={false} {...f.box('username')} />
            <SecretBox label="Mail password" help="Many providers call this an app password." hint={email.state.secretHint} {...f.box('password')} />
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label="Messages come from" help="An address your mail account may send from." type="email" autoComplete="off" {...f.box('fromAddress')} />
              <TextField label="Name on messages" autoComplete="off" {...f.box('fromName')} />
            </div>
            <CheckboxField
              label="Let people register and sign in with email"
              help="Save with this off first, send yourself a test message, then switch it on."
              checked={f.on('enabled')}
              onChange={(e) => f.set('enabled', e.target.checked)}
            />
          </>
        )}
      </SettingForm>
    </>
  );
}

const on = (s: SettingState) => (s.source === 'NONE' ? false : s.enabled);

function CheckBox({ who, checked, onChange }: { who: string; checked: boolean; onChange: (v: boolean) => void }) {
  return (
    <CheckboxField
      label={`Ask ${who} to check the details when they are switched on`}
      help={`Off: saved without checking, for example while ${who} can’t be reached.`}
      checked={checked}
      onChange={(e) => onChange(e.target.checked)}
    />
  );
}

function TestMail() {
  const test = useMutation({ mutationFn: sendTestMail });
  return (
    <>
      <Button variant="secondary" loading={test.isPending} onClick={() => test.mutate()}>
        Send me a test message
      </Button>
      {test.isSuccess && <p role="status" className="text-[14px] font-semibold text-success-ink">Sent to {test.data.sentTo}. Check that it arrived.</p>}
      {test.isError && (
        <p role="alert" className="text-[14px] text-danger-ink">
          {test.error instanceof ApiError ? test.error.message : 'The message wasn’t sent. Try again.'}
        </p>
      )}
    </>
  );
}

function PayHereCard({ settings: s }: { settings: PaymentSettings }) {
  const queryClient = useQueryClient();
  const badge =
    s.provider === 'PAYHERE'
      ? { on: true, label: s.sandbox ? 'On, sandbox (test cards)' : 'On, live payments' }
      : s.provider === 'TEST'
        ? { on: false, label: 'Built-in test payments' }
        : { on: false, label: s.source === 'NONE' ? 'Not set up' : 'Off' };
  return (
    <SettingForm
      title="PayHere"
      intro={
        <p>
          In PayHere, open Settings → Domains &amp; Credentials and add the domain below. PayHere approves it, then shows its Merchant
          Secret. The sandbox has its own Merchant ID and secret.
        </p>
      }
      badge={badge}
      initial={{
        sandbox: s.source === 'NONE' ? s.sandboxBlocked === null : s.sandbox,
        merchantId: s.merchantId,
        merchantSecret: '',
        appId: s.appId,
        appSecret: '',
        enabled: s.source !== 'NONE' && s.enabled,
        check: true,
      }}
      savedAt={s.savedAt}
      unreadable={!s.secretReadable}
      save={(values) => savePaymentSettings({ ...values, version: s.version })}
      remove={s.source === 'SAVED' ? removePaymentSettings : undefined}
      removeText="Plans can’t be bought any more, unless the server has its own PayHere details. Plans already bought stay."
      onDone={(next) => {
        queryClient.setQueryData(paymentSettingsKey, next);
        void queryClient.invalidateQueries({ queryKey: billingKeys.plans() });
      }}
    >
      {(f) => {
        const blocked = f.on('sandbox') ? s.sandboxBlocked : s.liveBlocked;
        return (
          <>
            <CopyLine label="Domain for PayHere" value={s.domain} />
            <CopyLine label="Where PayHere reports payments (sent automatically)" value={s.notifyUrl} />
            <SelectField
              label="PayHere account"
              value={f.on('sandbox') ? 'sandbox' : 'live'}
              onChange={(e) => f.set('sandbox', e.target.value === 'sandbox')}
            >
              <option value="sandbox">Sandbox: test cards, no real money</option>
              <option value="live">Live: real payments</option>
            </SelectField>
            {blocked && (
              <Alert tone="warning" title="These can be saved, but not switched on here">
                <p>{blocked}</p>
              </Alert>
            )}
            <TextField label="Merchant ID" inputMode="numeric" autoComplete="off" {...f.box('merchantId')} />
            <SecretBox label="Merchant Secret" help="The one PayHere shows for this domain." hint={s.merchantSecretHint} {...f.box('merchantSecret')} />
            <p className="border-t border-border pt-4 text-[14px] text-muted">
              For refunds from this site, create an API key in PayHere under Settings → API Keys. Without it, refunds are made in
              PayHere.
            </p>
            <div className="grid gap-4 sm:grid-cols-2">
              <TextField label="App ID (optional)" autoComplete="off" spellCheck={false} {...f.box('appId')} />
              <SecretBox label="App Secret (optional)" help="Goes with the App ID." hint={s.appSecretHint} {...f.box('appSecret')} />
            </div>
            <CheckboxField
              label="Take payments with these details"
              help="Payments begun before a change still count for 48 hours."
              checked={f.on('enabled')}
              onChange={(e) => f.set('enabled', e.target.checked)}
            />
            <CheckboxField
              label="Ask PayHere to check the App ID and App Secret"
              help="PayHere has no way to check the Merchant Secret; make one sandbox payment to be sure."
              checked={f.on('check')}
              onChange={(e) => f.set('check', e.target.checked)}
            />
          </>
        );
      }}
    </SettingForm>
  );
}
