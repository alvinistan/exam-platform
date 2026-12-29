// A mail server for the end-to-end tests only (infra/compose/docker-compose.e2e.yml). It takes messages from
// identity-service over plain SMTP and delivers them nowhere: the tests read them back over HTTP.
//
// SMTP :2525                 one account, e2e / e2e-mail-password
// HTTP :8097/messages?to=…   the messages sent to an address, oldest first
import { createServer as createHttp } from 'node:http';
import { createServer as createSmtp } from 'node:net';

const HTTP_PORT = Number(process.env.PORT ?? 8097);
const SMTP_PORT = Number(process.env.SMTP_PORT ?? 2525);
const LOGIN = '\0e2e\0e2e-mail-password';
const messages = [];

/** The plain-text body, whatever way it was encoded. */
function body(raw) {
  const [head, ...rest] = raw.split('\r\n\r\n');
  const text = rest.join('\r\n\r\n');
  if (/^content-transfer-encoding:\s*base64/im.test(head)) return Buffer.from(text, 'base64').toString('utf8');
  if (!/^content-transfer-encoding:\s*quoted-printable/im.test(head)) return text;
  const bytes = text.replace(/=\r\n/g, '').replace(/=([0-9A-F]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)));
  return Buffer.from(bytes, 'latin1').toString('utf8');
}

createSmtp((socket) => {
  let buffer = '';
  let state = 'command';
  let signedIn = false;
  let to = [];
  const say = (line) => socket.write(line + '\r\n');
  const login = (value) => {
    signedIn = Buffer.from(value, 'base64').toString('utf8').endsWith(LOGIN);
    state = 'command';
    say(signedIn ? '235 ok' : '535 wrong user name or password');
  };
  const command = (line) => {
    const verb = line.slice(0, 4).toUpperCase();
    if (state === 'auth') return login(line);
    if (verb === 'EHLO') return socket.write('250-fake-mail\r\n250-AUTH PLAIN\r\n250 8BITMIME\r\n');
    if (verb === 'AUTH') {
      const value = line.split(' ')[2];
      if (value) return login(value);
      state = 'auth';
      return say('334 ');
    }
    if (verb === 'QUIT') {
      say('221 bye');
      return socket.end();
    }
    if (verb === 'MAIL' && !signedIn) return say('530 sign in first');
    if (verb === 'RCPT') to.push(line.replace(/^.*<(.*)>.*$/, '$1').toLowerCase());
    if (verb === 'DATA') {
      state = 'data';
      return say('354 go ahead');
    }
    say('250 ok');
  };
  socket.on('error', () => {});
  socket.on('data', (chunk) => {
    buffer += chunk.toString('latin1');
    for (;;) {
      const end = state === 'data' ? '\r\n.\r\n' : '\r\n';
      const at = buffer.indexOf(end);
      if (at < 0) return;
      const piece = buffer.slice(0, at);
      buffer = buffer.slice(at + end.length);
      if (state === 'data') {
        messages.push({ to, text: body(Buffer.from(piece.replace(/\r\n\.\./g, '\r\n.'), 'latin1').toString('utf8')) });
        to = [];
        state = 'command';
        say('250 kept');
      } else {
        command(piece);
      }
    }
  });
  say('220 fake-mail');
}).listen(SMTP_PORT, () => console.log(`Fake mail on :${SMTP_PORT}`));

createHttp((req, res) => {
  const url = new URL(req.url, 'http://localhost');
  if (url.pathname === '/healthz') return res.end('ok');
  if (url.pathname !== '/messages') {
    res.writeHead(404);
    return res.end();
  }
  const to = (url.searchParams.get('to') ?? '').toLowerCase();
  res.writeHead(200, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(messages.filter((m) => m.to.includes(to)).map((m) => m.text)));
}).listen(HTTP_PORT);
