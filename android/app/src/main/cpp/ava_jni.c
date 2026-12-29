#define _GNU_SOURCE
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <sched.h>
#include "tinyasr.h"
static tinyasr_models *g_models=NULL;
static tinyasr_file *g_file=NULL;
static char g_err[512];
static int pin_big(void){
 int cap[64],n=0,max=0,big=0;
 for(;n<64;n++){char p[96];snprintf(p,sizeof p,"/sys/devices/system/cpu/cpu%d/cpu_capacity",n);FILE*f=fopen(p,"r");
  if(!f){snprintf(p,sizeof p,"/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq",n);f=fopen(p,"r");}
  if(!f)break;if(fscanf(f,"%d",&cap[n])!=1)cap[n]=0;fclose(f);if(cap[n]>max)max=cap[n];}
 cpu_set_t set;CPU_ZERO(&set);
 for(int i=0;i<n;i++) if(max>0&&cap[i]*10>=max*9){CPU_SET(i,&set);big++;}
 if(big>0) sched_setaffinity(0,sizeof set,&set);
 return big;
}
JNIEXPORT jstring JNICALL Java_com_heab1920_ava_TinyAsr_nativeLoad(JNIEnv*env,jobject thiz,jstring asr,jstring vad,jstring para){
 if(g_models) return (*env)->NewStringUTF(env,"");
 const char*a=(*env)->GetStringUTFChars(env,asr,NULL);
 const char*v=(*env)->GetStringUTFChars(env,vad,NULL);
 const char*p=(*env)->GetStringUTFChars(env,para,NULL);
 g_err[0]=0;
 g_models=tinyasr_load_file(a,v,g_err,sizeof g_err);
 if(g_models){ char e2[256]; tinyasr_set_para_file(g_models,p,e2,sizeof e2); }
 (*env)->ReleaseStringUTFChars(env,asr,a);(*env)->ReleaseStringUTFChars(env,vad,v);(*env)->ReleaseStringUTFChars(env,para,p);
 return (*env)->NewStringUTF(env,g_models?"":g_err);
}
JNIEXPORT jstring JNICALL Java_com_heab1920_ava_TinyAsr_nativeNewFile(JNIEnv*env,jobject thiz,jstring lang,jstring keywords,jint beam){
 if(!g_models) return (*env)->NewStringUTF(env,"Model not loaded");
 if(g_file){tinyasr_file_free(g_file);g_file=NULL;}
 const char*l=(*env)->GetStringUTFChars(env,lang,NULL);
 const char*k=keywords?(*env)->GetStringUTFChars(env,keywords,NULL):NULL;
 g_err[0]=0;
 { int big=pin_big(); tinyasr_set_threads(g_models,big>0?big:4); }
 if(beam<1)beam=1; if(beam>8)beam=8;
 g_file=tinyasr_file_new(g_models,l,(uint32_t)beam,g_err,sizeof g_err); /* 1 greedy (fast) .. 4 default (accurate) */
 if(g_file&&k&&k[0]) tinyasr_file_set_context(g_file,k,NULL,NULL,0);
 (*env)->ReleaseStringUTFChars(env,lang,l); if(k)(*env)->ReleaseStringUTFChars(env,keywords,k);
 return (*env)->NewStringUTF(env,g_file?"":g_err);
}
JNIEXPORT void JNICALL Java_com_heab1920_ava_TinyAsr_nativePush(JNIEnv*env,jobject thiz,jfloatArray arr){
 if(!g_file)return; jsize n=(*env)->GetArrayLength(env,arr); float*buf=malloc(sizeof(float)*n);
 (*env)->GetFloatArrayRegion(env,arr,0,n,buf); tinyasr_file_push(g_file,buf,n); free(buf);
}
JNIEXPORT void JNICALL Java_com_heab1920_ava_TinyAsr_nativePushRange(JNIEnv*env,jobject thiz,jfloatArray arr,jint off,jint len){
 if(!g_file||len<=0)return; float*buf=malloc(sizeof(float)*len);
 (*env)->GetFloatArrayRegion(env,arr,off,len,buf); tinyasr_file_push(g_file,buf,len); free(buf);
}
JNIEXPORT jstring JNICALL Java_com_heab1920_ava_TinyAsr_nativeNext(JNIEnv*env,jobject thiz){
 if(!g_file)return NULL; const char*s=tinyasr_file_next(g_file); return s?(*env)->NewStringUTF(env,s):NULL;
}
JNIEXPORT void JNICALL Java_com_heab1920_ava_TinyAsr_nativeFinish(JNIEnv*env,jobject thiz){ if(g_file)tinyasr_file_finish(g_file); }
JNIEXPORT jfloat JNICALL Java_com_heab1920_ava_TinyAsr_nativeProgress(JNIEnv*env,jobject thiz){ return g_file?tinyasr_file_progress(g_file):0; }
JNIEXPORT jfloat JNICALL Java_com_heab1920_ava_TinyAsr_nativePosition(JNIEnv*env,jobject thiz){ return g_file?tinyasr_file_position(g_file):0; }
JNIEXPORT void JNICALL Java_com_heab1920_ava_TinyAsr_nativeFreeFile(JNIEnv*env,jobject thiz){ if(g_file){tinyasr_file_free(g_file);g_file=NULL;} }
