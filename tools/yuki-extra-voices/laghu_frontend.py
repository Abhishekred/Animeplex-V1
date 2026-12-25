import json
from devanagari_text import to_model_text
from text_chunking import prepare_text_prompt
from spm_unigram import SentencePieceUnigram
tok=SentencePieceUnigram(open('/tokenizer.model','rb').read())
def prompts(text):
    text,bad=to_model_text(text)
    if bad: raise ValueError("Unsupported speech text")
    def make(s):
        s,d=prepare_text_prompt(s,False,False,True,True,{'–':',','—':',','‘':"'",'’':"'"})
        ids=tok.encode(s)
        if tok.unk_id in ids: raise ValueError("Unsupported speech token")
        return ids,d+2
    out=[];chunk=''
    for word in text.split():
        next=(chunk+' '+word).strip()
        if chunk and len(make(next)[0])>25:
            out.append(make(chunk));chunk=word
        else:chunk=next
    if chunk:out.append(make(chunk))
    if not out or any(len(x[0])>80 for x in out):raise ValueError("Speech text too long")
    return json.dumps(out)
