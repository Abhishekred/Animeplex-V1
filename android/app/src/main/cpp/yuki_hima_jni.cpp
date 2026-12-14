// Native ARM64 acceleration of the pinned MIT-licensed Hima inference core.
#include <jni.h>
#include "hima.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace {
std::mutex lock;
std::unique_ptr<hima::Model> model;
std::string loadedPath;
std::string fromString(JNIEnv* env,jstring s) {
  if(!s)return {};
  const char* p=env->GetStringUTFChars(s,nullptr);
  if(!p)return {};
  std::string out(p);env->ReleaseStringUTFChars(s,p);return out;
}
hima::Model& get(const std::string& path,int threads) {
  if(!model) { model=std::make_unique<hima::Model>(path,std::max(1,std::min(4,threads)));loadedPath=path; }
  if(path!=loadedPath)throw std::runtime_error("Unexpected model path");
  return *model;
}
void u16(std::vector<uint8_t>& a,size_t at,uint16_t n){a[at]=n&255;a[at+1]=n>>8;}
void u32(std::vector<uint8_t>& a,size_t at,uint32_t n){for(int i=0;i<4;i++)a[at+i]=(n>>(8*i))&255;}
jbyteArray wav(JNIEnv* env,const std::vector<float>& samples){
  if(samples.empty()||samples.size()>24000u*35u)return nullptr;
  std::vector<uint8_t> a(44+samples.size()*2);
  std::memcpy(a.data(),"RIFF",4);u32(a,4,a.size()-8);std::memcpy(a.data()+8,"WAVEfmt ",8);
  u32(a,16,16);u16(a,20,1);u16(a,22,1);u32(a,24,24000);u32(a,28,48000);u16(a,32,2);u16(a,34,16);
  std::memcpy(a.data()+36,"data",4);u32(a,40,samples.size()*2);
  float peak=0;for(float v:samples)if(std::isfinite(v))peak=std::max(peak,std::abs(v));
  float gain=peak>.97f?.97f/peak:1.f;
  for(size_t i=0;i<samples.size();i++){float v=std::isfinite(samples[i])?samples[i]*gain:0.f;int16_t q=(int16_t)(std::clamp(v,-1.f,1.f)*32767.f);u16(a,44+2*i,(uint16_t)q);}
  auto out=env->NewByteArray((jsize)a.size());if(out)env->SetByteArrayRegion(out,0,(jsize)a.size(),reinterpret_cast<const jbyte*>(a.data()));return out;
}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_spyou_watch_1app_YukiHimaNative_nativeWarm(JNIEnv* env,jobject,jstring path,jint threads){
  try{std::lock_guard<std::mutex> g(lock);get(fromString(env,path),threads);return JNI_TRUE;}catch(...){return JNI_FALSE;}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_spyou_watch_1app_YukiHimaNative_nativeRender(JNIEnv* env,jobject,jstring path,jint threads,jbyteArray bytes,jstring voice,jlong seed,jint maxFrames){
  try {
    if(!bytes)return nullptr;
    jsize size=env->GetArrayLength(bytes);if(size<=0||size>8192)return nullptr;
    std::string text((size_t)size,'\0');env->GetByteArrayRegion(bytes,0,size,reinterpret_cast<jbyte*>(&text[0]));
    if(env->ExceptionCheck())return nullptr;
    std::string name=fromString(env,voice);if(name!="Meera"&&name!="Sneha"&&name!="Nandini")return nullptr;
    std::lock_guard<std::mutex> g(lock);
    auto& m=get(fromString(env,path),threads);
    auto ids=m.encode(hima::normalize_text(text,"hi"));if(ids.empty()||ids.size()>512)return nullptr;
    auto v=m.voice(name);
    hima::Model::Job job;job.ids=std::move(ids);job.voice=&v;job.seed=(uint64_t)seed;
    job.max_frames=std::max(12,std::min((int)maxFrames,m.config().max_frames));
    auto frames=m.generate_batch({job});
    if(frames.empty()||frames[0].empty())return nullptr;
    return wav(env,m.decode(frames[0]));
  }catch(...){return nullptr;}
}
