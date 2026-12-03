// A stand-in for an AI provider that speaks the OpenAI API, used only by the end-to-end tests (AI extension Phase 14).
// It is never part of a real deployment: only infra/compose/docker-compose.e2e.yml starts it and points
// knowledge-service's OpenAI and "OpenAI-compatible" providers at it. It costs nothing and sends nothing anywhere.
//
// It plays both roles the AI layer needs, by reading the fixed instructions knowledge-service sends:
//   writer   ("You write multiple-choice …")  fill-in-the-word questions made from the evidence sentences,
//            each citing the evidence it came from, so the platform's own grounding rules pass
//   checker  ("You check multiple-choice …")  answers blind from the evidence: for a picture question ("Look at
//            Figure 8.1 …") the option that is that figure's caption; otherwise the option that completes a sentence
//            found in the evidence, quoting that sentence exactly
// /embeddings returns bag-of-words vectors (texts that share words are close); /models lists the fake models.
//
// No dependencies: Node's built-in http only.
import { createServer } from 'node:http';

const PORT = Number(process.env.PORT ?? 8098);
const KEY = process.env.API_KEY ?? 'e2e-fake-ai-key';

const STOP = new Set(
  (
    'the and for are with that this from which what into its has have was were not but they their them than then when ' +
    'will can all any one two use used also each such more most very these those there where while about'
  ).split(' '),
);
const FALLBACK = ['membrane', 'nitrogen', 'gravity', 'magnet', 'friction', 'enzyme'];

/** Every <evidence id="E1" …>text</evidence> block of a prompt. */
function evidence(prompt) {
  const out = [];
  for (const m of prompt.matchAll(/<evidence id="([^"]+)"[^>]*>\n([\s\S]*?)\n<\/evidence>/g)) out.push({ id: m[1], text: m[2] });
  return out;
}

/** Sentences long enough to ask about, with a last word worth blanking out. */
function sentences(text) {
  return text
    .split(/(?<=[.!?])\s+|\n+/)
    .map((s) => s.trim().replace(/\s+/g, ' '))
    .map((s) => s.replace(/^Chapter \d+ [A-Z][a-z]+ /, ''))
    .filter((s) => /^[A-Z]/.test(s) && s.split(' ').length >= 6)
    .map((s) => {
      const m = /^(.*\S)\s+([A-Za-z][A-Za-z-]{3,})([.!?])$/.exec(s);
      return m && !STOP.has(m[2].toLowerCase()) ? { sentence: s, stem: m[1], word: m[2] } : null;
    })
    .filter(Boolean);
}

function words(text) {
  return [...new Set(text.toLowerCase().match(/[a-z]{5,}/g) ?? [])].filter((w) => !STOP.has(w));
}

function write(system, prompt) {
  const count = Number(/Write (\d+) (?:question|variation)/.exec(prompt)?.[1] ?? 1);
  const difficulty = /Difficulty: all (SIMPLE|MEDIUM|HARD)/.exec(prompt)?.[1] ?? 'SIMPLE';
  const avoid = prompt.split('Do not repeat these questions')[1] ?? '';
  const blocks = evidence(prompt);
  const pool = words(blocks.map((b) => b.text).join(' '));
  const questions = [];
  for (const b of blocks) {
    for (const s of sentences(b.text)) {
      if (questions.length >= count) break;
      const question = `Which word completes this sentence from the textbook? “${s.stem} …”`;
      if (avoid.includes(question.slice(0, 60))) continue;
      const others = [...pool, ...FALLBACK].filter((w) => w !== s.word.toLowerCase());
      const wrong = [];
      for (let i = 0; wrong.length < 3 && i < others.length; i++) {
        const w = others[(i * 7 + questions.length * 3) % others.length];
        if (!wrong.includes(w)) wrong.push(w);
      }
      const at = questions.length % 4;
      const options = [...wrong];
      options.splice(at, 0, s.word.toLowerCase());
      questions.push({
        question,
        options,
        correct: 'ABCD'[at],
        explanation: `The textbook says: “${s.sentence}” The other words don't complete that sentence.`,
        keyPoints: [s.sentence],
        difficulty,
        evidence: [b.id],
      });
    }
  }
  return { questions };
}

function check(prompt) {
  const q = /<question>\n([\s\S]*?)\n<\/question>/.exec(prompt)?.[1] ?? '';
  const stem = /“(.*) …”/.exec(q)?.[1];
  const options = [...q.matchAll(/^([A-D])\. (.*)$/gm)].map((m) => ({ letter: m[1], text: m[2] }));
  const text = evidence(prompt)
    .map((b) => b.text)
    .join('\n')
    .replace(/\s+/g, ' ');
  // a picture question from a book figure: the option the evidence gives as that figure's caption
  const figure = /^Look at Figure (\S+) from the book\./.exec(q)?.[1];
  if (figure) {
    const at = text.toLowerCase().indexOf(`figure ${figure} `); // books write "Figure" or "FIGURE"
    const caption = at < 0 ? '' : text.slice(at, at + 400);
    const o = options.find((x) => caption.includes(x.text.replace(/…$/, '').trim()));
    if (o) {
      const quote = o.text.replace(/…$/, '').trim();
      return { answer: o.letter, supported: true, quote, confidence: 'HIGH', issues: [] };
    }
  }
  for (const o of options) {
    if (!stem) break;
    const sentence = `${stem} ${o.text}`;
    const at = text.toLowerCase().indexOf(sentence.toLowerCase());
    if (at >= 0) {
      return { answer: o.letter, supported: true, quote: text.slice(at, at + sentence.length), confidence: 'HIGH', issues: [] };
    }
  }
  return {
    answer: null,
    supported: false,
    quote: '',
    confidence: 'LOW',
    issues: [{ code: 'NOT_IN_EVIDENCE', note: 'Not found.' }],
  };
}

/** A small, stable bag-of-words vector. */
function vector(text, dimensions) {
  const v = new Array(dimensions).fill(0);
  for (const w of text.toLowerCase().split(/[^a-z0-9]+/)) {
    if (w.length > 2) {
      let h = 0;
      for (const c of w) h = (h * 31 + c.charCodeAt(0)) | 0;
      v[((h % dimensions) + dimensions) % dimensions] += 1;
    }
  }
  v[dimensions - 1] += 0.01;
  return v;
}

function send(res, status, body) {
  const out = JSON.stringify(body);
  res.writeHead(status, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(out) });
  res.end(out);
}

createServer(async (req, res) => {
  const url = new URL(req.url, 'http://fake-ai');
  if (url.pathname === '/healthz') return send(res, 200, { ok: true });
  if (req.headers.authorization !== `Bearer ${KEY}`) return send(res, 401, { error: { message: 'Wrong API key.' } });
  let raw = '';
  for await (const chunk of req) raw += chunk;
  const body = raw ? JSON.parse(raw) : {};

  if (req.method === 'GET' && url.pathname === '/v1/models') {
    return send(res, 200, { data: [{ id: 'e2e-writer' }, { id: 'e2e-checker' }, { id: 'e2e-embedding' }] });
  }
  if (req.method === 'POST' && url.pathname === '/v1/embeddings') {
    const input = Array.isArray(body.input) ? body.input : [body.input];
    const dims = body.dimensions ?? 768;
    return send(res, 200, {
      data: input.map((t, index) => ({ index, embedding: vector(String(t), dims) })),
      usage: { prompt_tokens: input.reduce((n, t) => n + Math.ceil(String(t).length / 4), 0) },
    });
  }
  if (req.method === 'POST' && url.pathname === '/v1/chat/completions') {
    const messages = body.messages ?? [];
    const system = messages.find((m) => m.role === 'system')?.content ?? '';
    const prompt = messages
      .filter((m) => m.role === 'user')
      .map((m) => m.content)
      .join('\n');
    const reply = system.startsWith('You write multiple-choice')
      ? write(system, prompt)
      : system.startsWith('You check multiple-choice')
        ? check(prompt)
        : {};
    return send(res, 200, {
      choices: [{ message: { role: 'assistant', content: JSON.stringify(reply) }, finish_reason: 'stop' }],
      usage: { prompt_tokens: Math.ceil(prompt.length / 4), completion_tokens: 200 },
    });
  }
  return send(res, 404, { error: { message: `No such path ${url.pathname}` } });
}).listen(PORT, () => console.log(`fake AI provider on :${PORT}`));
