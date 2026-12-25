// Android adapter for RL10x/tiny-voca-indic-30m; upstream inference is unmodified.
#include <jni.h>
#include "tts.h"
#include "m22_frontend.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
namespace {
std::mutex lock;
std::unique_ptr<TtsModel> model;
std::string loadedPath;
std::string stringOf(JNIEnv* e,jstring s) {
    if(!s)return {}; const char* p=e->GetStringUTFChars(s,nullptr); if(!p)return {};
    std::string v(p);e->ReleaseStringUTFChars(s,p);return v;
}
TtsModel& get(const std::string& path,int threads) {
    if(path.empty())throw std::runtime_error("No model path");
    if(!model || path!=loadedPath) { auto next=TtsModel::load(path,std::clamp(threads,1,4));model=std::move(next);loadedPath=path; }
    return *model;
}
void u16(std::vector<uint8_t>& a,size_t at,uint16_t n){a[at]=n&255;a[at+1]=n>>8;}
void u32(std::vector<uint8_t>& a,size_t at,uint32_t n){for(int i=0;i<4;i++)a[at+i]=(n>>(8*i))&255;}
constexpr size_t maxSamples=24000u*45u;
jbyteArray wav(JNIEnv* e,const std::vector<float>& w,int sr) {
    if(w.empty()||w.size()>maxSamples||sr!=24000)return nullptr;
    std::vector<uint8_t> a(44+w.size()*2);
    memcpy(a.data(),"RIFF",4);u32(a,4,a.size()-8);memcpy(a.data()+8,"WAVEfmt ",8);
    u32(a,16,16);u16(a,20,1);u16(a,22,1);u32(a,24,sr);u32(a,28,sr*2);u16(a,32,2);u16(a,34,16);
    memcpy(a.data()+36,"data",4);u32(a,40,w.size()*2);
    float peak=0;for(float v:w)if(std::isfinite(v))peak=std::max(peak,std::abs(v));
    if(peak<0.00001f)return nullptr;
    const float gain=peak>.98f?.98f/peak:1.f;
    for(size_t i=0;i<w.size();++i){float v=std::isfinite(w[i])?w[i]*gain:0.f;u16(a,44+2*i,(uint16_t)(int16_t)std::lround(std::clamp(v,-1.f,1.f)*32767.f));}
    auto out=e->NewByteArray((jsize)a.size());if(out)e->SetByteArrayRegion(out,0,(jsize)a.size(),reinterpret_cast<const jbyte*>(a.data()));return out;
}
}
extern "C" JNIEXPORT jboolean JNICALL Java_com_spyou_watch_1app_YukiIndicNative_nativeWarm(JNIEnv* e,jobject,jstring path,jint threads){
    try {std::lock_guard<std::mutex> g(lock);get(stringOf(e,path),threads);return JNI_TRUE;}catch(...){return JNI_FALSE;}
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_spyou_watch_1app_YukiIndicNative_nativeRender(JNIEnv* e,jobject,jstring path,jint threads,jbyteArray bytes,jstring style,jlong seed,jfloat speed){
    try {
        if(!bytes)return nullptr;jsize n=e->GetArrayLength(bytes);if(n<=0||n>4096)return nullptr;
        std::string text(n,'\0');e->GetByteArrayRegion(bytes,0,n,reinterpret_cast<jbyte*>(text.data()));if(e->ExceptionCheck())return nullptr;
        std::lock_guard<std::mutex> g(lock);auto& m=get(stringOf(e,path),threads);
        const auto name=stringOf(e,style);const auto& styles=m.styles();auto it=std::find(styles.begin(),styles.end(),name);
        if(it==styles.end())return nullptr;int index=int(it-styles.begin());
        M22Frontend g2p(nullptr,m.symbols(),m.languages());
        if(m.meta_string("frontend_fingerprint")!=M22Frontend::fingerprint())return nullptr;
        const auto& voices=m.voices();auto voice=std::find(voices.begin(),voices.end(),"hi_f");if(voice==voices.end())return nullptr;std::vector<float> wave;int calls=0;
        std::function<void(const std::string&,int)> read=[&](const std::string& part,int depth){
            if(depth>8||++calls>48)throw std::runtime_error("Text too long");
            M22Phonemized p;try{p=g2p.phonemize(part,"hi");}catch(const M22NothingToPronounce&){return;}
            if(int(p.ids.size())<=m.max_tokens()-12){
                try{TtsOptions o;o.style=index;o.voice=int(voice-voices.begin());o.langs=p.langs.data();o.seed=(uint64_t)seed+calls;o.speed=std::clamp(speed,.5f,2.f);auto w=m.synthesize(p.ids,p.stress,o);
                    if(w.size()+wave.size()>maxSamples)throw std::runtime_error("Audio too long");
                    wave.insert(wave.end(),w.begin(),w.end());return;
                }catch(const UtteranceTooLong&){}
            }
            auto parts=m22_shorter(part);if(parts.empty())throw std::runtime_error("Text cannot be split");
            for(auto& s:parts)read(s,depth+1);
        };
        for(auto& s:m22_sentences(m22_finished(text)))read(s,0);
        return wav(e,wave,m.sample_rate());
    }catch(...){return nullptr;}
}
