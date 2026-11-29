import * as THREE from 'three';
import {GLTFLoader} from 'three/addons/loaders/GLTFLoader.js';
import {VRMLoaderPlugin, VRMUtils} from '@pixiv/three-vrm';

const status = document.querySelector('#status');
const renderer = new THREE.WebGLRenderer({alpha: true, antialias: true});
renderer.setPixelRatio(Math.min(devicePixelRatio, 1.5));
renderer.setSize(innerWidth, innerHeight);
document.body.appendChild(renderer.domElement);
const scene = new THREE.Scene();
scene.add(new THREE.HemisphereLight(0xffffff, 0xb8adc7, 2));
const key = new THREE.DirectionalLight(0xffffff, 2);
key.position.set(1, 2, 3);
scene.add(key);
const camera = new THREE.PerspectiveCamera(30, innerWidth / innerHeight, .01, 100);
const loader = new GLTFLoader();
loader.register(parser => new VRMLoaderPlugin(parser));
try {
  const gltf = await loader.loadAsync('/avatar.vrm');
  const avatar = gltf.userData.vrm;
  if (!avatar) throw new Error('VRM required');
  VRMUtils.rotateVRM0(avatar);
  scene.add(avatar.scene);
  const box = new THREE.Box3().setFromObject(avatar.scene);
  const center = box.getCenter(new THREE.Vector3());
  const size = box.getSize(new THREE.Vector3());
  const bone = name => avatar.humanoid.getNormalizedBoneNode(name);
  const pose = (name, axis, angle) => { const b = bone(name); if (b) b.rotation[axis] = angle; };
  // Measure the downward direction on this rig, including its VRM0 root transform.
  function down(side) {
    const arm = bone(side+'UpperArm'), hand = bone(side+'Hand');
    if (!arm || !hand) return side === 'left' ? 1 : -1;
    const point = new THREE.Vector3();
    const original = arm.rotation.z;
    const y = hand.getWorldPosition(point).y;
    arm.rotation.z += .08;
    const sign = hand.getWorldPosition(point).y < y ? 1 : -1;
    arm.rotation.z = original;
    return sign;
  }
  const left = down('left'), right = down('right');
  const facing = avatar.scene.rotation.y;
  const frame = () => {
    const w = renderer.domElement.clientWidth, h = renderer.domElement.clientHeight;
    if (!w || !h) return;
    camera.aspect = w/h;
    camera.position.set(center.x, center.y, center.z + size.y * 2.18);
    camera.lookAt(center); camera.updateProjectionMatrix();
    renderer.setSize(w, h, false);
  };
  renderer.domElement.style.cssText = 'width:100%;height:100%;display:block';
  new ResizeObserver(frame).observe(document.body);
  frame();
  let started = -10, taps = 0, walking = false, direction = 0, talking = false;
  window.wave = () => { started = performance.now()/1000; taps++; };
  window.walk = (moving, sign) => { walking = moving; direction = sign; };
  window.talk = value => { talking = value; };
  let previous = performance.now();
  status.remove();
  renderer.setAnimationLoop(now => {
    const t = now/1000, dt = Math.min((now-previous)/1000,.06);
    previous = now;
    const u = Math.min(1, Math.max(0, (t-started)/2));
    const pulse = Math.sin(Math.PI*u);
    const wave = taps%3 === 1 ? pulse : 0, bow = taps%3 === 2 ? pulse : 0;
    const turn = taps%3 === 0 && pulse > .001 ? 2*Math.PI*u*u*(3-2*u) : 0;
    const stride = walking ? Math.sin(t*7) : 0;
    const sway = Math.sin(t*.85);
    const yaw = walking ? direction*.86 : .42*Math.sin(t*.44);
    avatar.scene.rotation.y += (facing+yaw+turn-avatar.scene.rotation.y)*Math.min(1,dt*7);
    pose('leftUpperArm','z',left*(1.32+.035*sway));
    pose('rightUpperArm','z',right*(1.32-2.38*wave));
    pose('rightLowerArm','z',right*(-.66*wave+.34*wave*Math.sin(t*16)));
    pose('leftUpperArm','x',.23*stride); pose('rightUpperArm','x',-.23*stride);
    pose('spine','x',.025*Math.sin(t*1.7)+.25*bow);
    pose('hips','z',.035*sway); pose('chest','y',.08*sway);
    pose('head','x',.07*Math.sin(t*.7)+.17*bow);
    pose('head','z',.08*sway+.12*wave);
    pose('leftUpperLeg','x',.39*stride); pose('rightUpperLeg','x',-.39*stride);
    pose('leftLowerLeg','x',-.38*Math.max(0,stride));
    pose('rightLowerLeg','x',-.38*Math.max(0,-stride));
    avatar.expressionManager?.setValue('blink',Math.max(0,1-Math.abs(t%4.8-2)*9));
    avatar.expressionManager?.setValue('happy',.1+.65*pulse);
    avatar.expressionManager?.setValue('aa',talking ? .32*Math.abs(Math.sin(t*10)) : 0);
    avatar.update(dt);
    renderer.render(scene,camera);
  });
} catch { status.textContent = 'Could not open VRM. Choose the file again.'; }
