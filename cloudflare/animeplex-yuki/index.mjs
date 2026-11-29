const voice = 'U5UXnPygDjprjuoeZRK4';
const auth = 'https://iwiujqjipotwvigvaaid.supabase.co/auth/v1/user';
const publicKey = 'sb_publishable_A436wPL9-Bfc6mg4dtUkQQ_2WLkfY9t';
const fail = (status, error) => Response.json({error}, {status});

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (request.method !== 'POST' || !['/chat','/speech'].includes(path)) return fail(404, 'Not found');
    if (!(await env.IP_LIMIT.limit({key: request.headers.get('CF-Connecting-IP') || 'guest'})).success) return fail(429, 'Please try again shortly');
    const header = request.headers.get('Authorization');
    let caller = 'guest:' + (request.headers.get('CF-Connecting-IP') || 'guest');
    if (header) {
      if (!header.startsWith('Bearer ')) return fail(401, 'Invalid session');
      const user = await fetch(auth, {headers: {Authorization: header, apikey: publicKey}});
      if (!user.ok) return fail(401, 'Reopen AnimePlex to refresh your login');
      const {id} = await user.json();
      if (!id) return fail(401, 'Invalid session');
      caller = id;
    } else if (path === '/speech') return fail(401, 'Sign in to use the ElevenLabs voice');
    if (!(await env.USER_LIMIT.limit({key: caller})).success) return fail(429, 'Please try again shortly');
    if (Number(request.headers.get('content-length')) > 16000) return fail(413, 'Message too long');
    const raw = await request.text();
    if (raw.length > 16000) return fail(413, 'Message too long');
    let data;
    try { data = JSON.parse(raw); } catch { return fail(400, 'Invalid message'); }
    if (path === '/speech') {
      if (!env.ELEVENLABS_API_KEY) return fail(503, 'Voice is not configured');
      if (typeof data?.text !== 'string' || !data.text.trim() || data.text.length > 800) return fail(400, 'Invalid text');
      const audio = await fetch('https://api.elevenlabs.io/v1/text-to-speech/' + voice, {
        method:'POST', headers:{'xi-api-key':env.ELEVENLABS_API_KEY,'content-type':'application/json'},
        body:JSON.stringify({model_id:'eleven_multilingual_v2',text:data.text}),
      });
      if (!audio.ok) return fail(502, 'Voice is unavailable');
      return new Response(audio.body,{headers:{'Content-Type':'audio/mpeg','Cache-Control':'no-store'}});
    }
    const messages = data?.messages;
    if (!Array.isArray(messages) || !messages.length || messages.length > 12 ||
        !messages.every(m => m && ['user','assistant'].includes(m.role) && typeof m.content === 'string' && m.content.length <= 1200) ||
        messages.at(-1).role !== 'user') return fail(400, 'Invalid conversation');
    const answer = await env.AI.run('@cf/meta/llama-3.3-70b-instruct-fp8-fast', {
      messages:[{role:'system',content:'You are the friendly AnimePlex companion Yuki. Speak in the language and script of the user. Reply briefly and naturally. You can discuss movies and anime. Never claim that you have performed device actions.'}, ...messages],
      max_tokens:200,
    });
    if (!answer.response?.trim()) return fail(502, 'Please try again');
    return Response.json({reply: answer.response.trim().slice(0,800)}, {headers:{'Cache-Control':'no-store'}});
  }
};
