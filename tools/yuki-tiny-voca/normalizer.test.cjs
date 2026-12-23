const assert = require('node:assert/strict');
const {normalizeHi}=require('../../android/app/src/main/assets/yuki_tiny_voca/hindi_norm.js');
for(const text of ['आज मौसम अच्छा है।','मेरी ट्रेन 7:30 बजे है।','आज 33 watt का charger है।','अरे Yuki, ₹150 का plan है।']) {
  const result=normalizeHi(text,{english:true});
  assert(result.length>0); assert(/[\u0900-\u097f]/.test(result)); assert(!/\d/.test(result));
  console.log(result);
}
