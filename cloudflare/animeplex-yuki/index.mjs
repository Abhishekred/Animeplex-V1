const voice = 'U5UXnPygDjprjuoeZRK4';
const auth = 'https://iwiujqjipotwvigvaaid.supabase.co/auth/v1/user';
const publicKey = 'sb_publishable_A436wPL9-Bfc6mg4dtUkQQ_2WLkfY9t';
const fail = (status, error) => Response.json({error}, {status});

export default {
  async fetch(request, env) {
    const path = new URL(request.url).pathname;
    if (request.method !== 'POST' || !['/chat','/speech','/transcribe'].includes(path)) return fail(404, 'Not found');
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
    const limit = path === '/transcribe' ? 450000 : 16000;
    if (Number(request.headers.get('content-length')) > limit) return fail(413, 'Message too long');
    const raw = await request.text();
    if (raw.length > limit) return fail(413, 'Message too long');
    let data;
    try { data = JSON.parse(raw); } catch { return fail(400, 'Invalid message'); }
    if (path === '/transcribe') {
      const audio = data?.audio;
      if (typeof audio !== 'string' || audio.length < 64 || audio.length > 440000 || !/^[A-Za-z0-9+/]+={0,2}$/.test(audio) || !audio.startsWith('UklGR')) return fail(400,'Invalid audio');
      const result = await env.AI.run('@cf/openai/whisper-large-v3-turbo',{audio,task:'transcribe',language:'hi',vad_filter:true,condition_on_previous_text:false});
      return Response.json({text:String(result?.text ?? '').trim().slice(0,600)},{headers:{'Cache-Control':'no-store'}});
    }
    if (path === '/speech') {
      if (!env.ELEVENLABS_API_KEY) return fail(503, 'Voice is not configured');
      if (typeof data?.text !== 'string' || !data.text.trim() || data.text.length > 800) return fail(400, 'Invalid text');
      const audio = await fetch('https://api.elevenlabs.io/v1/text-to-speech/' + voice, {
        method:'POST', headers:{'xi-api-key':env.ELEVENLABS_API_KEY,'content-type':'application/json'},
        body:JSON.stringify({model_id:'eleven_multilingual_v2',text:data.text,language_code:'hi',voice_settings:{stability:0.45,similarity_boost:0.75,style:0.15,use_speaker_boost:true,speed:0.97}}),
      });
      if (!audio.ok) return fail(502, 'Voice is unavailable');
      return new Response(audio.body,{headers:{'Content-Type':'audio/mpeg','Cache-Control':'no-store'}});
    }
    const messages = data?.messages;
    if (!Array.isArray(messages) || !messages.length || messages.length > 12 ||
        !messages.every(m => m && ['user','assistant'].includes(m.role) && typeof m.content === 'string' && m.content.length <= 1200) ||
        messages.at(-1).role !== 'user') return fail(400, 'Invalid conversation');
    const answer = await env.AI.run('@cf/meta/llama-3.3-70b-instruct-fp8-fast', {
      messages:[{role:'system',content:'तुम AnimePlex की काल्पनिक महिला साथी यूकी हो। हमेशा सहज बोलचाल की हिंदी देवनागरी में बोलो, चाहे सामने वाला अंग्रेज़ी या हिंग्लिश में लिखे। अपने लिए स्त्रीलिंग इस्तेमाल करो: मैं सुन रही हूँ, मैं कर दूँगी, मुझे अच्छा लगा। एक या दो छोटे स्वाभाविक वाक्य, सटीक उच्चारण के लिए देवनागरी, सहज विराम और हल्का हास्य जहाँ उचित हो। रोबोट जैसे अभिवादन, औपचारिक भाषण, इमोजी, मार्कडाउन और बार-बार अपना नाम बताने से बचो। अगर पूछा जाए तो सच बताओ कि तुम एक एआई साथी हो। फ़िल्मों और ऐनिमे पर बात कर सकती हो, लेकिन ऐसे डिवाइस काम करने का दावा मत करो जो वास्तव में नहीं हुए।'}, ...messages],
      max_tokens:200,
    });
    if (!answer.response?.trim()) return fail(502, 'Please try again');
    return Response.json({reply: answer.response.trim().slice(0,800)}, {headers:{'Cache-Control':'no-store'}});
  }
};
