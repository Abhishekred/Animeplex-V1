
import * as THREE from 'three';
import {OrbitControls} from 'three/addons/controls/OrbitControls.js';
import {GLTFLoader} from 'three/addons/loaders/GLTFLoader.js';
import {VRMLoaderPlugin, VRMUtils} from '@pixiv/three-vrm';
import {VRMAnimationLoaderPlugin, createVRMAnimationClip} from '@pixiv/three-vrm-animation';
const motionLoader=new GLTFLoader();motionLoader.register(p=>new VRMAnimationLoaderPlugin(p));
let mixer,action,clips=[],elapsed=0,nextAt=0,walking=false,walkOffset=0,armSigns={};
async function loadMotions(model){
 const names=['world-walk','rb-idle','rb-idle-2','rb-idle-3','rb-wave','rb-happy','rb-think','rb-relaxed','rb-nod','rb-shrug'];
 for(const name of names){try{
 const data=await motionLoader.loadAsync('motions/'+name+'.vrma');
 const raw=createVRMAnimationClip(data.userData.vrmAnimations[0],model);
 const clip=new THREE.AnimationClip(name,raw.duration,raw.tracks.filter(t=>t.name.endsWith('.quaternion')&&!t.name.toLowerCase().includes('lookat')));
 if(clip.tracks.length)clips.push(clip);
 if(name==='world-walk'&&!action){walking=true;walkOffset=-Math.min(distance*.35,1.2);play(clip,2.4);}
 }catch(e){console.warn('Motion unavailable',name,e);}}
}
function play(clip,seconds){if(!mixer)return;const next=mixer.clipAction(clip);if(action===next){next.reset().play();}else{next.reset().fadeIn(.3).play();action?.fadeOut(.3);action=next;}nextAt=elapsed+seconds;}
function armSign(side){const arm=vrm.humanoid.getNormalizedBoneNode(side+'UpperArm'),hand=vrm.humanoid.getNormalizedBoneNode(side+'Hand');if(!arm||!hand)return side==='left'?1:-1;const p=new THREE.Vector3(),y=hand.getWorldPosition(p).y,original=arm.rotation.z;arm.rotation.z+=.08;const sign=hand.getWorldPosition(p).y<y?1:-1;arm.rotation.z=original;return sign;}
const status=document.getElementById('status');
const scene=new THREE.Scene(), camera=new THREE.PerspectiveCamera(35,innerWidth/innerHeight,.01,100);
const renderer=new THREE.WebGLRenderer({antialias:true,alpha:true});
renderer.setPixelRatio(Math.min(devicePixelRatio,2));renderer.setSize(innerWidth,innerHeight);document.body.appendChild(renderer.domElement);
scene.add(new THREE.HemisphereLight(0xffffff,0x777799,2));
const light=new THREE.DirectionalLight(0xffffff,2);light.position.set(2,4,3);scene.add(light);
const controls=new OrbitControls(camera,renderer.domElement);controls.enableDamping=true;controls.enablePan=true;controls.minDistance=.15;controls.maxDistance=12;
controls.touches.TWO=THREE.TOUCH.DOLLY_PAN;
let vrm, glb, center=new THREE.Vector3(0,1,0), distance=3;
window.resetCamera=()=>{controls.target.copy(center);camera.position.copy(center).add(new THREE.Vector3(0,0,distance));controls.update();};
window.resetCamera();
window.setExpression=(name)=>{if(!vrm?.expressionManager)return;for(const key of ['happy','angry','sad','surprised','relaxed'])vrm.expressionManager.setValue(key,key===name?1:0);};
const manager=new THREE.LoadingManager();
// Selected files must be self-contained; never fetch their external references.
manager.setURLModifier(url=>{if(/^(blob:|data:)/i.test(url))return url;throw Error('External resources are not supported; select a self-contained GLB or VRM');});
const loader=new GLTFLoader(manager);loader.register(parser=>new VRMLoaderPlugin(parser));
window.loadModel=async()=>{try {
const bytes=Uint8Array.from(atob(window.modelParts.join('')),c=>c.charCodeAt(0));window.modelParts=[];
const gltf=await loader.parseAsync(bytes.buffer,'');vrm=gltf.userData.vrm;
const model=vrm?vrm.scene:gltf.scene;if(!model)throw Error('Model has no scene');
if(vrm)VRMUtils.rotateVRM0(vrm);else glb=model;
scene.add(model);model.updateMatrixWorld(true);
const bounds=new THREE.Box3().setFromObject(model);const diagonal=bounds.getSize(new THREE.Vector3()).length();
if(bounds.isEmpty()||!Number.isFinite(diagonal)||diagonal<=0)throw Error('Model has no valid geometry');
bounds.getCenter(center);distance=Math.max(.5,diagonal*1.45);
if(glb){controls.maxDistance=Math.max(12,distance*4);controls.minDistance=Math.min(.15,distance*.1);camera.far=Math.max(100,distance*10);camera.updateProjectionMatrix();renderer.setPixelRatio(Math.min(devicePixelRatio,1.5));renderer.setSize(innerWidth,innerHeight);}
window.resetCamera();mixer=new THREE.AnimationMixer(model);
if(vrm){armSigns={left:armSign('left'),right:armSign('right')};loadMotions(vrm);}
else {
 const clip=gltf.animations.find(c=>Number.isFinite(c.duration)&&c.duration>0&&c.tracks.length);
 if(clip){mixer.clipAction(clip).reset().setLoop(THREE.LoopRepeat,Infinity).setEffectiveWeight(1).setEffectiveTimeScale(1).play();mixer.update(0);}
 model.updateMatrixWorld(true);
 renderer.render(scene,camera);
}
status.textContent=glb&&!gltf.animations.some(c=>Number.isFinite(c.duration)&&c.duration>0&&c.tracks.length)?'No embedded animation':'';window.YukiStatus?.postMessage(vrm?'ready':'ready-glb');
}catch(e){status.textContent=String(e);window.YukiStatus?.postMessage(String(e));}};window.modelParts=[];window.YukiStatus?.postMessage('renderer-ready');
const clock=new THREE.Clock();let t=0,glbFrameTime=0;
renderer.setAnimationLoop(()=>{let dt=clock.getDelta();if(glb){glbFrameTime+=Math.max(0,dt);if(glbFrameTime+.0005<1/30)return;dt=glbFrameTime;glbFrameTime=0;}dt=Math.min(dt,glb ? .5 : .05);t+=dt;
if(vrm){elapsed+=dt;if(action&&elapsed>=nextAt){walking=false;const options=clips.filter(c=>c.name!=='world-walk');if(options.length){const choices=options.filter(c=>c!==action.getClip());const pool=choices.length?choices:options;const clip=pool[Math.floor(Math.random()*pool.length)];play(clip,Math.max(3,clip.duration));}else{action.fadeOut(.3);action=null;}}if(walking){walkOffset=Math.min(0,walkOffset+dt*.5);}else{walkOffset*=Math.exp(-dt*5);}vrm.scene.position.z=walkOffset;if(action){mixer.update(dt);}else{const bone=(n)=>vrm.humanoid.getNormalizedBoneNode(n);
const spine=bone('spine'),head=bone('head'),left=bone('leftUpperArm'),right=bone('rightUpperArm');
if(spine)spine.rotation.x=.025*Math.sin(t*1.8);
if(head){head.rotation.y=.08*Math.sin(t*.65);head.rotation.z=.035*Math.sin(t*.9);}
if(left)left.rotation.z=armSigns.left*1.05+.025*Math.sin(t*1.5);
if(right)right.rotation.z=armSigns.right*1.05-.025*Math.sin(t*1.5);
}const phase=t%4.7;vrm.expressionManager?.setValue('blink',phase<.18?Math.sin(phase/.18*Math.PI):0);
vrm.update(dt);}else if(glb){mixer?.update(dt);glb.updateMatrixWorld(true);}
controls.update();renderer.render(scene,camera);});
addEventListener('resize',()=>{camera.aspect=innerWidth/innerHeight;camera.updateProjectionMatrix();renderer.setSize(innerWidth,innerHeight);});
