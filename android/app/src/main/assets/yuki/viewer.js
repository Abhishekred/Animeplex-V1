
import * as THREE from 'three';
import {OrbitControls} from 'three/addons/controls/OrbitControls.js';
import {GLTFLoader} from 'three/addons/loaders/GLTFLoader.js';
import {VRMLoaderPlugin, VRMUtils} from '@pixiv/three-vrm';
const status=document.getElementById('status');
const scene=new THREE.Scene(), camera=new THREE.PerspectiveCamera(35,innerWidth/innerHeight,.01,100);
const renderer=new THREE.WebGLRenderer({antialias:true,alpha:true});
renderer.setPixelRatio(Math.min(devicePixelRatio,2));renderer.setSize(innerWidth,innerHeight);document.body.appendChild(renderer.domElement);
scene.add(new THREE.HemisphereLight(0xffffff,0x777799,2));
const light=new THREE.DirectionalLight(0xffffff,2);light.position.set(2,4,3);scene.add(light);
const controls=new OrbitControls(camera,renderer.domElement);controls.enableDamping=true;controls.enablePan=true;controls.minDistance=.15;controls.maxDistance=12;
controls.touches.TWO=THREE.TOUCH.DOLLY_PAN;
let vrm, center=new THREE.Vector3(0,1,0), distance=3;
window.resetCamera=()=>{controls.target.copy(center);camera.position.copy(center).add(new THREE.Vector3(0,0,distance));controls.update();};
window.resetCamera();
window.setExpression=(name)=>{if(!vrm?.expressionManager)return;for(const key of ['happy','angry','sad','surprised','relaxed'])vrm.expressionManager.setValue(key,key===name?1:0);};
const loader=new GLTFLoader();loader.register(parser=>new VRMLoaderPlugin(parser));
window.loadModel=async()=>{try {
const bytes=Uint8Array.from(atob(window.modelParts.join('')),c=>c.charCodeAt(0));window.modelParts=[];
const gltf=await loader.parseAsync(bytes.buffer,'');vrm=gltf.userData.vrm;if(!vrm)throw Error('File is not a VRM character');
VRMUtils.rotateVRM0(vrm);scene.add(vrm.scene);
const bounds=new THREE.Box3().setFromObject(vrm.scene);bounds.getCenter(center);distance=Math.max(.5,bounds.getSize(new THREE.Vector3()).length()*1.45);window.resetCamera();
status.textContent='';window.YukiStatus?.postMessage('ready');
}catch(e){status.textContent=String(e);window.YukiStatus?.postMessage(String(e));}};window.modelParts=[];window.YukiStatus?.postMessage('renderer-ready');
const clock=new THREE.Clock();let t=0;
renderer.setAnimationLoop(()=>{const dt=Math.min(clock.getDelta(),.05);t+=dt;
if(vrm){const bone=(n)=>vrm.humanoid.getNormalizedBoneNode(n);
const spine=bone('spine'),head=bone('head'),left=bone('leftUpperArm'),right=bone('rightUpperArm');
if(spine)spine.rotation.x=.025*Math.sin(t*1.8);
if(head){head.rotation.y=.08*Math.sin(t*.65);head.rotation.z=.035*Math.sin(t*.9);}
if(left)left.rotation.z=-1.05+.025*Math.sin(t*1.5);
if(right)right.rotation.z=1.05-.025*Math.sin(t*1.5);
const phase=t%4.7;vrm.expressionManager?.setValue('blink',phase<.18?Math.sin(phase/.18*Math.PI):0);
vrm.update(dt);}
controls.update();renderer.render(scene,camera);});
addEventListener('resize',()=>{camera.aspect=innerWidth/innerHeight;camera.updateProjectionMatrix();renderer.setSize(innerWidth,innerHeight);});
