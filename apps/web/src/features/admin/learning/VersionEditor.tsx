import { useState, type FormEvent, type ReactNode } from 'react';
import { SelectField, TextAreaField, TextField } from '@/components/ui';
import {
  KNOWLEDGE_SCOPES,
  usePromptVariables,
  type KnowledgeScope,
  type OutputFormat,
  type Qualification,
  type VersionInput,
} from './promptsApi';

const VARIABLE = /\{\{\s*([^{}]*?)\s*}}/g;

function numberOrNull(v: string) {
  return v.trim() === '' ? null : Number(v);
}

/**
 * The texts and settings of one prompt version. Versions never change once saved, so this always makes a new one.
 * Unknown {{variables}} are shown before saving; the server refuses them too.
 */
export function VersionEditor({
  id,
  initial,
  onSubmit,
  before,
}: {
  id: string;
  initial: VersionInput;
  onSubmit: (v: VersionInput) => void;
  /** Fields shown above the texts (for a new prompt: its name, key and scope). */
  before?: ReactNode;
}) {
  const variables = usePromptVariables();
  const [system, setSystem] = useState(initial.systemInstruction ?? '');
  const [user, setUser] = useState(initial.userTemplate);
  const [format, setFormat] = useState<OutputFormat>(initial.outputFormat);
  const [schema, setSchema] = useState(initial.outputSchema ? JSON.stringify(initial.outputSchema, null, 2) : '');
  const [temperature, setTemperature] = useState(initial.temperature?.toString() ?? '');
  const [tokens, setTokens] = useState(initial.maxOutputTokens?.toString() ?? '');
  const [chars, setChars] = useState(initial.maxOutputChars?.toString() ?? '');
  const [knowledge, setKnowledge] = useState<KnowledgeScope>(initial.knowledgeScope);
  const [qualification, setQualification] = useState<Qualification | ''>(initial.qualificationFilter ?? '');
  const [note, setNote] = useState('');
  const [tried, setTried] = useState(false);

  const known = new Set((variables.data ?? []).map((v) => v.name));
  const unknown = [...`${system}\n${user}`.matchAll(VARIABLE)]
    .map((m) => m[1] ?? '')
    .filter((n) => variables.isSuccess && !known.has(n));
  let parsedSchema: unknown = null;
  let schemaError: string | undefined;
  if (format === 'JSON') {
    try {
      parsedSchema = schema.trim() === '' ? null : JSON.parse(schema);
      if (parsedSchema === null || typeof parsedSchema !== 'object' || Array.isArray(parsedSchema))
        schemaError = 'Enter a JSON Schema object.';
    } catch {
      schemaError = 'This isn’t valid JSON.';
    }
  }
  const errors = {
    user: user.trim() === '' ? 'Enter the user template.' : undefined,
    unknown: unknown.length > 0 ? `Not on the list: ${[...new Set(unknown)].map((n) => `{{${n}}}`).join(', ')}` : undefined,
    schema: schemaError,
    temperature: temperature !== '' && !(Number(temperature) >= 0 && Number(temperature) <= 2) ? 'From 0 to 2.' : undefined,
    tokens: tokens !== '' && !(Number(tokens) >= 256 && Number(tokens) <= 32000) ? 'From 256 to 32,000.' : undefined,
    chars: chars !== '' && !(Number(chars) >= 1000 && Number(chars) <= 200000) ? 'From 1,000 to 200,000.' : undefined,
  };
  const submit = (e: FormEvent) => {
    e.preventDefault();
    setTried(true);
    if (Object.values(errors).some(Boolean)) return;
    onSubmit({
      systemInstruction: system.trim() || null,
      userTemplate: user,
      outputFormat: format,
      outputSchema: format === 'JSON' ? parsedSchema : null,
      modelId: initial.modelId,
      temperature: numberOrNull(temperature),
      maxOutputTokens: numberOrNull(tokens),
      maxOutputChars: numberOrNull(chars),
      knowledgeScope: knowledge,
      qualificationFilter: qualification === '' ? null : qualification,
      note: note.trim() || null,
    });
  };

  return (
    <form id={id} onSubmit={submit} className="flex flex-col gap-3" noValidate>
      {before}
      <TextAreaField
        label="System instruction"
        help="The standing instructions. A prompt without one can’t be turned on."
        rows={8}
        value={system}
        maxLength={50000}
        className="font-mono text-[13px]"
        onChange={(e) => setSystem(e.target.value)}
      />
      <TextAreaField
        label="User template"
        help="Sent for each subtopic. Use {{variables}} from the list below."
        rows={8}
        value={user}
        maxLength={50000}
        className="font-mono text-[13px]"
        error={tried ? (errors.user ?? errors.unknown) : errors.unknown}
        onChange={(e) => setUser(e.target.value)}
      />
      {variables.data && (
        <details className="rounded-md border border-border px-3 py-2 text-[13px]">
          <summary className="cursor-pointer font-semibold">Variables you can use ({variables.data.length})</summary>
          <dl className="mt-2 grid gap-x-3 gap-y-1 sm:grid-cols-[auto_1fr]">
            {variables.data.map((v) => (
              <div key={v.name} className="contents">
                <dt>
                  <code>{`{{${v.name}}}`}</code>
                </dt>
                <dd className="text-muted">{v.description}</dd>
              </div>
            ))}
          </dl>
        </details>
      )}
      <div className="grid gap-3 sm:grid-cols-2">
        <SelectField label="Output" value={format} onChange={(e) => setFormat(e.target.value as OutputFormat)}>
          <option value="LESSON_BLOCKS">Lesson blocks (the standard lesson format)</option>
          <option value="JSON">JSON with its own schema</option>
        </SelectField>
        <SelectField label="Knowledge used" value={knowledge} onChange={(e) => setKnowledge(e.target.value as KnowledgeScope)}>
          {Object.entries(KNOWLEDGE_SCOPES).map(([k, label]) => (
            <option key={k} value={k}>
              {label}
            </option>
          ))}
        </SelectField>
      </div>
      {format === 'JSON' && (
        <TextAreaField
          label="Output schema (JSON Schema)"
          rows={6}
          value={schema}
          className="font-mono text-[13px]"
          error={tried ? errors.schema : undefined}
          onChange={(e) => setSchema(e.target.value)}
        />
      )}
      <div className="grid gap-3 sm:grid-cols-4">
        <SelectField
          label="Qualification"
          value={qualification}
          onChange={(e) => setQualification(e.target.value as Qualification | '')}
        >
          <option value="">Any</option>
          <option value="AS">AS only</option>
          <option value="A_LEVEL">A Level</option>
        </SelectField>
        <TextField
          label="Temperature"
          inputMode="decimal"
          placeholder="Default"
          value={temperature}
          error={tried ? errors.temperature : undefined}
          onChange={(e) => setTemperature(e.target.value)}
        />
        <TextField
          label="Max output tokens"
          inputMode="numeric"
          placeholder="Default"
          value={tokens}
          error={tried ? errors.tokens : undefined}
          onChange={(e) => setTokens(e.target.value)}
        />
        <TextField
          label="Max characters"
          inputMode="numeric"
          placeholder="Default"
          value={chars}
          error={tried ? errors.chars : undefined}
          onChange={(e) => setChars(e.target.value)}
        />
      </div>
      <TextField label="What changed (optional)" value={note} maxLength={1000} onChange={(e) => setNote(e.target.value)} />
    </form>
  );
}
