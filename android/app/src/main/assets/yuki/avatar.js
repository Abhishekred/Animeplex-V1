import * as THREE from 'three';
import {OrbitControls} from 'three/addons/controls/OrbitControls.js';
import {GLTFLoader} from 'three/addons/loaders/GLTFLoader.js';
import {VRMLoaderPlugin, VRMUtils} from '@pixiv/three-vrm';
import {VRMAnimationLoaderPlugin, createVRMAnimationClip} from '@pixiv/three-vrm-animation';

const stage = window.yukiStage === true;
const status = document.querySelector('#status');
const renderer = new THREE.WebGLRenderer({alpha: true, antialias: true});
renderer.setPixelRatio(Math.min(devicePixelRatio, stage ? 1.25 : 1.5));
renderer.setSize(innerWidth, innerHeight);
document.body.appendChild(renderer.domElement);
const scene = new THREE.Scene();
scene.add(new THREE.HemisphereLight(0xffffff, 0xb8adc7, stage ? 1.15 : 2));
const key = new THREE.DirectionalLight(stage ? 0xffe1ed : 0xffffff, stage ? 1.1 : 2);
key.position.set(1, 2, 3);
scene.add(key);
const camera = new THREE.PerspectiveCamera(30, innerWidth / innerHeight, .01, 100);
let orbit = null;
function initOrbit(center, distance) {
  if (!stage) return;
  orbit = new OrbitControls(camera, renderer.domElement);
  orbit.enableDamping = true; orbit.enablePan = false;
  orbit.minDistance = distance * .38; orbit.maxDistance = distance * 2.1;
  orbit.touches.TWO = THREE.TOUCH.DOLLY_PAN;
  orbit.target.copy(center); orbit.update(); orbit.saveState();
  window.yukiResetCamera = () => orbit.reset();
}
function stageEvent(event) { if (stage) window.StageBridge?.event(JSON.stringify(event)); }
const loader = new GLTFLoader();
loader.register(parser => new VRMLoaderPlugin(parser));
try {
  const gltf = await loader.loadAsync('/avatar.vrm');
  const avatar = gltf.userData.vrm;
  if (!avatar) {
    // A generic GLB has its own rig and clips, not a VRM humanoid.
    const model=gltf.scene;
    if(!model)throw Error('GLB scene missing');
    scene.add(model);model.updateMatrixWorld(true);
    const bounds=new THREE.Box3().setFromObject(model);
    const center=bounds.getCenter(new THREE.Vector3()),size=bounds.getSize(new THREE.Vector3());
    const radius=size.length()/2;
    if(bounds.isEmpty()||!Number.isFinite(radius)||radius<=0)throw Error('Invalid GLB geometry');
    const fit=()=>{
      const w=Math.max(1,innerWidth),h=Math.max(1,innerHeight);
      camera.aspect=w/h;
      const v=THREE.MathUtils.degToRad(camera.fov)/2;
      const angle=Math.min(v,Math.atan(Math.tan(v)*camera.aspect));
      const distance=radius/Math.sin(angle)*1.08;
      camera.near=Math.max(.0001,distance/1000);
      camera.far=Math.max(100,distance+radius*4);
      if(!orbit){camera.position.copy(center).add(new THREE.Vector3(0,0,distance)); camera.lookAt(center); if(stage)initOrbit(center,distance);}
      camera.updateProjectionMatrix();renderer.setSize(w,h);
    };
    renderer.setPixelRatio(Math.min(devicePixelRatio,1.25));
    new ResizeObserver(fit).observe(document.body);fit();
    const mixer=new THREE.AnimationMixer(model);
    const clip=gltf.animations.find(c=>Number.isFinite(c.duration)&&c.duration>0&&c.tracks.length);
    if(clip){
      mixer.clipAction(clip).reset().setLoop(THREE.LoopRepeat,Infinity).setEffectiveWeight(1).setEffectiveTimeScale(1).play();
      mixer.update(0);
    }
    // Use an elapsed clock independent of the WebGL callback timestamp.
    // Do not cap animation advancement to the render interval: a slow frame
    // still needs to advance the embedded clip by the time that elapsed.
    model.updateMatrixWorld(true);
    renderer.render(scene,camera);
    window.yukiRuntimeReady=true;
    stageEvent({type:"ready",kind:"glb"});
    status.textContent=clip?'':'No embedded animation';
    let previous=performance.now(),pending=0;
    function frame(){
      requestAnimationFrame(frame);
      const now=performance.now();
      pending+=Math.max(0,(now-previous)/1000);
      previous=now;
      if(pending+0.0005<1/30)return;
      const dt=pending;pending=0;
      if(clip)mixer.update(Math.min(dt,.5));
      model.updateMatrixWorld(true);
      orbit?.update(); renderer.render(scene,camera);
    }
    document.addEventListener('visibilitychange',()=>{previous=performance.now();pending=0;});
    requestAnimationFrame(frame);
  } else {
  VRMUtils.rotateVRM0(avatar);
  scene.add(avatar.scene);
  const box = new THREE.Box3().setFromObject(avatar.scene);
  const center = box.getCenter(new THREE.Vector3());
  const size = box.getSize(new THREE.Vector3());
  const bones=new Map(), targets=new Map();
  const bone=name=>{
    if(!bones.has(name)) bones.set(name,avatar.humanoid.getNormalizedBoneNode(name));
    return bones.get(name);
  };
  // Mix all pose layers before applying them. This also resets additive axes
  // every frame instead of accumulating a rotation while an animation plays.
  const pose=(name,axis,angle)=>{
    const b=bone(name); if(!b)return;
    if(!targets.has(b)) targets.set(b,{});
    targets.get(b)[axis]=angle;
  };
  const add=(name,axis,angle)=>{
    const b=bone(name); if(!b)return;
    pose(name,axis,(targets.get(b)?.[axis]||0)+angle);
  };
  function applyPose(dt){
    const k=1-Math.exp(-dt*13);
    for(const [b,axes] of targets){
      for(const axis of ['x','y','z']){
        if(axis in axes) b.rotation[axis]+=(axes[axis]-b.rotation[axis])*k;
      }
    }
  }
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
  // Authored VRMA clips are retargeted to whichever VRM is selected.
  // Only humanoid rotations are used; Android owns screen movement and
  // the facial expression controller remains independent of the clip.
  const motionLoader=new GLTFLoader();
  motionLoader.register(parser=>new VRMAnimationLoaderPlugin(parser));
  const motionNames=['rb-idle','rb-idle-2','rb-idle-3','rb-idle-talking','rb-idle-talking-2','rb-listen','rb-think','rb-think-2','rb-wave','rb-happy','rb-happy-2','rb-laugh','rb-sad','rb-angry','rb-shrug','rb-nod','rb-relaxed','world-walk','world-walk-slow','world-strafe-left','world-strafe-right','relaxed'];
  const mixer=new THREE.AnimationMixer(avatar.scene);
  const clips=new Map(), loading=new Map(), driven=new Map(), basePose=new Map();
  let motionAction=null, motionKey='', motionWeight=0, retiring=[];
  let idleVariant=0, idleVariantAt=0;
  const motionBones=new Map();
  async function loadMotion(name){
    if(loading.has(name))return loading.get(name);
    const task=(async()=>{
      try{
        const data=await motionLoader.loadAsync((window.yukiMotionPrefix||'/motions/')+name+'.vrma');
        const animation=data.userData.vrmAnimations?.[0];
        if(!animation)return;
        const raw=createVRMAnimationClip(animation,avatar);
        const tracks=raw.tracks.filter(track=>track.name.endsWith('.quaternion')&&!track.name.toLowerCase().includes('lookat'));
        if(!tracks.length)return;
        for(const track of tracks){
          const target=THREE.PropertyBinding.findNode(avatar.scene,THREE.PropertyBinding.parseTrackName(track.name).nodeName);
          if(target?.quaternion) motionBones.set(target,new THREE.Quaternion());
        }
        clips.set(name,new THREE.AnimationClip(name,raw.duration,tracks));
      }catch(error){console.warn('Yuki motion fallback:',name,error);}
    })();
    loading.set(name,task);
    return task;
  }
  // Load essentials before optional emotes; don't block model rendering.
  (async()=>{for(const name of ['rb-idle','world-walk','rb-idle-talking','rb-listen',...motionNames])await loadMotion(name);})();
  function restoreMotionBase(){
    for(const [node,q] of basePose)node.quaternion.copy(q);
    basePose.clear();
  }
  function updateMotion(t,dt,name,key,once=false){
    const clip=clips.get(name);
    const want=!!clip;
    if(name&&!clip)loadMotion(name);
    if(want&&key!==motionKey){
      if(motionAction){
        motionAction.fadeOut(.35);
        retiring.push({action:motionAction,end:t+.38});
      }
      const next=mixer.clipAction(clip);
      retiring=retiring.filter(item=>item.action!==next);
      next.reset().setEffectiveTimeScale(1).setEffectiveWeight(1);
      next.setLoop(once?THREE.LoopOnce:THREE.LoopRepeat,once?1:Infinity);
      next.clampWhenFinished=once;
      if(motionAction&&motionAction!==next)next.fadeIn(.35);
      next.play();
      motionAction=next;motionKey=key;
    }
    for(const item of retiring)if(t>=item.end&&item.action!==motionAction)item.action.stop();
    retiring=retiring.filter(item=>t<item.end);
    motionWeight+=((want?1:0)-motionWeight)*(1-Math.exp(-dt*7));
    if(!motionAction)return;
    if(!want&&motionWeight<.008){
      mixer.stopAllAction();motionAction=null;motionKey='';retiring=[];
      return;
    }
    for(const [node,q] of motionBones){q.copy(node.quaternion);basePose.set(node,q);}
    if(motionAction&&motionKey==='world-walk') motionAction.setEffectiveTimeScale(Math.max(.55,Math.min(1.5,walkSpeed/58)));
    mixer.update(dt);
    for(const [node,q] of basePose){
      node.quaternion.slerp(q,1-motionWeight);
    }
  }
  const left = down('left'), right = down('right');
  const facing = avatar.scene.rotation.y;
  const frame = () => {
    const w = renderer.domElement.clientWidth, h = renderer.domElement.clientHeight;
    if (!w || !h) return;
    camera.aspect = w/h;
    if (!orbit) {
      const fitDistance = stage ? size.y*1.68 : size.y*2.18;
      const target = center.clone(); if(stage)target.y+=size.y*.07;
      camera.position.copy(target).add(new THREE.Vector3(0,0,fitDistance));
      camera.lookAt(target); if(stage)initOrbit(target,fitDistance);
    }
    camera.updateProjectionMatrix();
    renderer.setSize(w, h, false);
  };
  renderer.domElement.style.cssText = 'width:100%;height:100%;display:block';
  new ResizeObserver(frame).observe(document.body);
  frame();
  let started = -10, taps = 0, walking = false, direction = 0, talking = false;
  window.wave = () => { if(performance.now()/1000<dizzyUntil)return; started = performance.now()/1000; taps++; };
  let walkSpeed=58;
  window.walk = (moving, sign, speed=58) => { walking = moving && performance.now()/1000>=dizzyUntil; if(walking) { direction = sign; walkSpeed=Math.max(24,Math.min(100,speed)); } };
  let phase='idle', reaction='neutral', listenWeight=0, thinkWeight=0, speakWeight=0, walkWeight=0, gait=0, sit=0;
  const origin=avatar.scene.position.clone();
  const desk=new THREE.Group();
  const mat=(color)=>new THREE.MeshStandardMaterial({color,roughness:.65});
  const part=(w,h,d,x,y,z,color)=>{const m=new THREE.Mesh(new THREE.BoxGeometry(w*size.y,h*size.y,d*size.y),mat(color));m.position.set(center.x+x*size.y,box.min.y+y*size.y,center.z+z*size.y);desk.add(m);return m;};
  part(.38,.025,.23,0,.42,.16,0x76516e);
  part(.025,.40,.025,-.16,.21,.09,0x53445e);part(.025,.40,.025,.16,.21,.09,0x53445e);
  part(.19,.015,.13,0,.448,.16,0x252b3a);
  const screen=part(.19,.13,.012,0,.515,.222,0x273549);screen.rotation.x=-.16;
  const glow=part(.17,.108,.004,0,.515,.212,0x73d6d2);glow.rotation.x=-.16;
  part(.23,.025,.20,0,.27,-.04,0x634a72);
  part(.02,.24,.02,-.09,.14,-.04,0x53445e);part(.02,.24,.02,.09,.14,-.04,0x53445e);
  desk.visible=false;scene.add(desk);
  window.yukiPhase = value => {
    const was=phase; phase=value; talking=value==='speaking';
    if(was==='speaking'&&value!=='speaking'&&reaction!=='neutral') emotionHoldUntil=performance.now()/1000+4;
  };
  window.talk = value => window.yukiPhase(value?'speaking':'idle');
  let emotionStart=0, emotionWeight=0, currentEmotion='neutral', emotionHoldUntil=0, emotionIntensity=.75;
  const durations={happy:5,sad:7,angry:10,love:11,caring:10,sleepy:8,sleep:18,surprised:3,laugh:5,cry:7,confused:5,shy:5,scared:5,thinking:6,bored:6,excited:5,dance:16,greeting:4,goodbye:4};
  window.yukiReaction = (value,intensity=.75) => {
    emotionIntensity=Number.isFinite(intensity)?Math.max(.25,Math.min(1,intensity)):.75;
    reaction=Object.prototype.hasOwnProperty.call(durations,value)?value:'neutral';
    emotionStart=performance.now()/1000;emotionHoldUntil=0;
    if(reaction!=='neutral'){walking=false;started=-100;}
  };
  // Anime emotion marks, independent of VRM-specific expression morphs.
  const moodFX=new THREE.Group();moodFX.visible=false;scene.add(moodFX);
  const marks={};
  for(const [name,draw] of Object.entries({
    caring:(c)=>{c.fillStyle='#ffd66e';c.strokeStyle='#fff5d1';c.lineWidth=5;c.beginPath();c.moveTo(64,105);c.bezierCurveTo(10,66,9,23,41,23);c.bezierCurveTo(54,23,62,32,64,40);c.bezierCurveTo(76,10,115,20,114,48);c.bezierCurveTo(113,70,87,91,64,105);c.fill();c.stroke();},
    love:(c)=>{c.fillStyle='#ff548f';c.strokeStyle='#fff1f7';c.lineWidth=5;c.beginPath();c.moveTo(64,105);c.bezierCurveTo(10,66,9,23,41,23);c.bezierCurveTo(54,23,62,32,64,40);c.bezierCurveTo(76,10,115,20,114,48);c.bezierCurveTo(113,70,87,91,64,105);c.fill();c.stroke();},
    angry:(c)=>{c.strokeStyle='#ff4054';c.lineWidth=13;c.lineCap='round';for(let i=0;i<4;i++){c.save();c.translate(64,64);c.rotate(i*Math.PI/2);c.beginPath();c.moveTo(10,-43);c.quadraticCurveTo(11,-11,43,-10);c.stroke();c.restore();}},
    shy:(c)=>{c.fillStyle='#ffc1d8';for(let i=0;i<3;i++){c.beginPath();c.ellipse(35+i*28,64,10,23,.55,0,Math.PI*2);c.fill();}},
    sad:(c)=>{c.fillStyle='#7bd8ff';c.beginPath();c.moveTo(64,12);c.bezierCurveTo(30,57,22,72,32,92);c.bezierCurveTo(47,124,91,119,98,88);c.bezierCurveTo(103,67,82,37,64,12);c.fill();}
  })){
    const canvas=document.createElement('canvas');canvas.width=canvas.height=128;
    draw(canvas.getContext('2d'));
    const texture=new THREE.CanvasTexture(canvas);texture.colorSpace=THREE.SRGBColorSpace;
    const material=new THREE.SpriteMaterial({map:texture,transparent:true,depthTest:false,depthWrite:false,opacity:0});
    const sprites=Array.from({length:name==='love'?3:2},()=>{const sprite=new THREE.Sprite(material.clone());sprite.renderOrder=45;sprite.visible=false;moodFX.add(sprite);return sprite;});
    marks[name]=sprites;
  }
  let stageTouch=null;
  function stageGesture(part,side,age,pose,add,expression){
    const p=age/2.15, gain=envelope(p,.18);
    if(gain<=0)return;
    const s=side==='left'?left:right, n=side==='left'?'left':'right', other=n==='left'?'right':'left';
    const nod=Math.sin(age*8)*gain;
    // Stage-only gestures are explicit joint movements, independent of expression morph support.
    if(part==='head'){
      add('head','x',.28*gain+.18*nod);add('head','z',.16*gain);add('spine','x',.12*gain);expression('happy',.9*gain);expression('blink',.65*gain*Math.max(0,Math.sin(age*6)));
    }else if(part==='face'){
      add('head','z',.36*gain);add('head','y',-.22*gain);add('head','x',-.13*gain);expression('surprised',.9*gain);expression('oh',.55*gain);expression('blink',.9*gain*Math.max(0,Math.sin(age*9)));
    }else if(part==='hand'||part==='arm'){
      pose(n+'UpperArm','z',s*(1.3-2.0*gain));pose(n+'LowerArm','z',-s*(.12+.95*gain-.28*gain*Math.sin(age*14)));pose(n+'UpperArm','x',-.35*gain);pose(n+'LowerArm','x',-.4*gain);add(n+'Hand','z',s*.35*gain*Math.sin(age*14));add('head','z',(n==='left'?-.18:.18)*gain);expression('happy',.9*gain);
    }else if(part==='leg'){
      add(n+'UpperLeg','x',-.34*gain);add(n+'LowerLeg','x',.7*gain);add(other+'UpperLeg','x',-.12*gain);add('head','x',.26*gain);add('spine','x',.1*gain);add('hips','z',(n==='left'?-.1:.1)*gain);expression('surprised',.7*gain);
    }else{
      add('spine','x',.24*gain);add('head','x',.20*gain+.08*nod);add('head','z',.15*gain);expression('happy',.65*gain);
    }
  }
  if(stage){
    // Raycast mesh geometry before selecting the nearest supported humanoid bone.
    // Multi-touch, orbit and swipes never count as taps.
    const canvas=renderer.domElement, ray=new THREE.Raycaster(), pointer=new THREE.Vector2();
    const zones=[
      ['face','right','leftEye','rightEye'],['face','right','jaw','leftEye'],['face','right','jaw','rightEye'],
      ['head','right','neck','head'],
      ['hand','left','leftHand','leftMiddleProximal'],['hand','right','rightHand','rightMiddleProximal'],
      ['arm','left','leftUpperArm','leftLowerArm'],['arm','left','leftLowerArm','leftHand'],
      ['arm','right','rightUpperArm','rightLowerArm'],['arm','right','rightLowerArm','rightHand'],
      ['leg','left','leftUpperLeg','leftLowerLeg'],['leg','left','leftLowerLeg','leftFoot'],
      ['leg','right','rightUpperLeg','rightLowerLeg'],['leg','right','rightLowerLeg','rightFoot'],
      ['body','right','hips','spine'],['body','right','spine','chest'],['body','right','chest','neck']
    ];
    let down=null; const active=new Set(); let lastTap=-Infinity;
    const point=new THREE.Vector3(), end=new THREE.Vector3(), segment=new THREE.Vector3(), closest=new THREE.Vector3();
    function nearestZone(hit){
      let best=Infinity, choice={part:'body',side:'right'};
      for(const [part,side,from,to] of zones){
        const b=avatar.humanoid.getRawBoneNode(from); if(!b)continue;
        const c=avatar.humanoid.getRawBoneNode(to);
        b.getWorldPosition(point); if(c)c.getWorldPosition(end); else end.copy(point);
        segment.subVectors(end,point);
        const len=segment.lengthSq(), fraction=len>1e-9?THREE.MathUtils.clamp(closest.subVectors(hit,point).dot(segment)/len,0,1):0;
        closest.copy(point).addScaledVector(segment,fraction);
        const d=hit.distanceToSquared(closest);
        if(d<best){best=d;choice={part,side};}
      }
      // Upper head/hair has no skeleton segment beyond the head joint.
      const head=avatar.humanoid.getRawBoneNode('head');
      if(head){head.getWorldPosition(point);if(hit.y>point.y+size.y*.065&&Math.abs(hit.x-point.x)<size.y*.20)choice={part:'head',side:'right'};}
      return choice;
    }
    function projectedZone(x,y,rect){
      const p=new THREE.Vector3(),u=new THREE.Vector2(),v=new THREE.Vector2(),tap=new THREE.Vector2(x,y),delta=new THREE.Vector2(),offset=new THREE.Vector2();
      const head=avatar.humanoid.getRawBoneNode('head'),foot=avatar.humanoid.getRawBoneNode('leftFoot');
      if(!head||!foot)return null;
      const screen=(b,out)=>{b.getWorldPosition(p).project(camera);out.set(rect.left+(p.x+1)*rect.width/2,rect.top+(1-p.y)*rect.height/2);};
      screen(head,u);screen(foot,v);const height=u.distanceTo(v);
      if(!Number.isFinite(height)||height<10)return null;
      let best=Infinity,choice=null;
      for(const [part,side,from,to] of zones){
        const b=avatar.humanoid.getRawBoneNode(from);if(!b)continue;const c=avatar.humanoid.getRawBoneNode(to);
        screen(b,u);if(c)screen(c,v);else v.copy(u);delta.subVectors(v,u);
        const len=delta.lengthSq();const fraction=len>1e-9?THREE.MathUtils.clamp(offset.subVectors(tap,u).dot(delta)/len,0,1):0;
        const d=offset.copy(u).addScaledVector(delta,fraction).distanceTo(tap);
        const tolerance=height*(part==='head'||part==='body'?.065:.035);
        if(d<tolerance&&d<best){best=d;choice={part,side};}
      }
      return choice;
    }
    canvas.style.touchAction='none';
    canvas.addEventListener('pointerdown',e=>{active.add(e.pointerId);down=active.size===1?{id:e.pointerId,x:e.clientX,y:e.clientY,t:performance.now()}:null;},true);
    canvas.addEventListener('pointermove',e=>{if(down&&Math.hypot(e.clientX-down.x,e.clientY-down.y)>12)down=null;},true);
    canvas.addEventListener('pointercancel',e=>{active.delete(e.pointerId);down=null;},true);
    canvas.addEventListener('pointerup',e=>{
      active.delete(e.pointerId);const start=down;down=null;
      const now=performance.now();if(!start||start.id!==e.pointerId||active.size||now-start.t>650||now-lastTap<220||Math.hypot(e.clientX-start.x,e.clientY-start.y)>12)return;
      const rect=canvas.getBoundingClientRect();pointer.set((e.clientX-rect.left)/rect.width*2-1,-(e.clientY-rect.top)/rect.height*2+1);
      ray.setFromCamera(pointer,camera);avatar.scene.updateMatrixWorld(true);
      const hit=ray.intersectObject(avatar.scene,true).find(h=>h.object.isMesh&&h.object.visible);
      // Narrow screen-space fallback for skinned meshes with stale raycast bounds.
      const choice=hit?nearestZone(hit.point):projectedZone(e.clientX,e.clientY,rect);if(!choice)return;
      const {part,side}=choice;lastTap=now;
      // Stop authored idle/emote clips so they cannot override the tap pose.
      // Restore the last saved procedural pose before the next animation frame.
      restoreMotionBase();mixer.stopAllAction();motionAction=null;motionKey='';retiring=[];motionWeight=0;
      window.yukiReaction('neutral');emotionWeight=0;currentEmotion='neutral';stageTouch={part,side,start:now/1000};
      stageEvent({type:'touch',part,side});
    },true);
    window.yukiStageMotion = motion => {
      stageTouch=null;
      const map={wave:'greeting',smile:'happy',laugh:'laugh',dance:'dance',sleep:'sleep',sad:'sad',surprised:'surprised',think:'thinking'};
      if(map[motion]){window.yukiReaction(map[motion],.8);return true;}
      if(motion==='nod'){window.yukiReaction('neutral');action='nod';actionStart=performance.now()/1000;actionLength=2.1;nextAction=actionStart+4;return true;}
      if(motion==='turnLeft'||motion==='turnRight'||motion==='spin'){stageTurnStart=performance.now()/1000;stageTurnAngle=motion==='spin'?2*Math.PI:motion==='turnLeft'?-Math.PI/2:Math.PI/2;return true;}
      return false;
    };
  }
  let stageTurnStart=-100,stageTurnAngle=0,stageTurnOffset=0;
  const idleActions=['look','stretch','hair','hands','shift','nod','check','wave','yawn','sway'];
  let action='', actionStart=0, actionLength=1, nextAction=performance.now()/1000+2.2;
  let lastAction='', idleSince=performance.now()/1000;
  let blinkStart=0,nextBlink=performance.now()/1000+1.5, blinkLength=.20;
  let gazeX=0,gazeY=0,targetGazeX=0,targetGazeY=0,nextGaze=0;
  let gestureStart=0,nextGesture=0,gestureSide=1,gestureType=0;
  let dragWeight=0, dragActive=false, dragX=0, dragY=0;
  // Native overlay already sends normalized drag displacement. Use its
  // direction changes rather than treating an ordinary one-way drag as a spin.
  let dizzyStart=-100,dizzyUntil=-100,dizzyWeight=0;
  let dragLast=null,dragVector=null,shakeEnergy=0,shakeTurns=0,shakeAngle=0;
  let lastDizzy=-100;
  const dizzyCaption=document.createElement('div');
  dizzyCaption.setAttribute('role','status');
  dizzyCaption.style.cssText='position:absolute;left:4%;right:4%;bottom:4%;padding:3px 5px;border-radius:10px;background:rgba(45,31,62,.84);color:#fff;text-align:center;font:11px sans-serif;pointer-events:none;display:none;z-index:5';
  document.body.appendChild(dizzyCaption);
  const dizzyFX=new THREE.Group();
  dizzyFX.visible=false;scene.add(dizzyFX);
  const ringMaterials=[];
  for(let i=0;i<2;i++){
    const material=new THREE.MeshBasicMaterial({color:i?0xffe8ab:0xffbd55,transparent:true,opacity:0,depthWrite:false,depthTest:false});
    ringMaterials.push(material);
    const ring=new THREE.Mesh(new THREE.TorusGeometry(size.y*(.102+i*.029),size.y*.0035,8,52,Math.PI*1.68),material);
    ring.rotation.set(Math.PI/2+.24*(i?1:-1),0,i*Math.PI);
    ring.renderOrder=40;
    dizzyFX.add(ring);
  }
  const starShape=new THREE.Shape();
  for(let i=0;i<10;i++){
    const a=Math.PI/2+i*Math.PI/5;
    const r=size.y*(i%2?.010:.023);
    if(i===0)starShape.moveTo(Math.cos(a)*r,Math.sin(a)*r);
    else starShape.lineTo(Math.cos(a)*r,Math.sin(a)*r);
  }
  starShape.closePath();
  const starGeometry=new THREE.ShapeGeometry(starShape);
  const dizzyStars=Array.from({length:5},(_,i)=>{
    const material=new THREE.MeshBasicMaterial({color:[0xffdc73,0xfff5c4,0xffbfe8][i%3],transparent:true,opacity:0,side:THREE.DoubleSide,depthTest:false,depthWrite:false});
    const mesh=new THREE.Mesh(starGeometry,material);mesh.renderOrder=41;
    dizzyFX.add(mesh);return mesh;
  });
  function beginDizzy(now){
    if(now-lastDizzy<9)return;
    lastDizzy=now;dizzyStart=now;dizzyUntil=now+5.6;
    walking=false;started=-100;reaction='neutral';emotionStart=-100;
    dizzyCaption.textContent='Arey… chakkar aa gaye! 💫';
    dizzyCaption.style.display='block';
  }
  window.yukiDrag=(active,x=0,y=0)=>{
    const now=performance.now()/1000;
    x=Math.max(-1,Math.min(1,Number(x)||0));
    y=Math.max(-1,Math.min(1,Number(y)||0));
    if(active&&!dragActive){dragLast=null;dragVector=null;shakeEnergy=0;shakeTurns=0;shakeAngle=0;}
    if(active&&dragLast){
      const dt=now-dragLast.t,dx=x-dragLast.x,dy=y-dragLast.y;
      const distance=Math.hypot(dx,dy);
      if(dt>0&&dt<.28&&distance>.035){
        const speed=distance/Math.max(.016,dt);
        const heading=Math.atan2(dy,dx);
        shakeEnergy=Math.max(0,shakeEnergy-dt*2.5)+Math.min(1,distance)*Math.min(1.6,speed/4);
        if(dragVector!==null&&speed>2.3){
          const angle=Math.atan2(Math.sin(heading-dragVector),Math.cos(heading-dragVector));
          if(Math.abs(angle)>1.25)shakeTurns++;
          shakeAngle+=angle;
        }
        dragVector=heading;
        if(shakeEnergy>1.6&&(shakeTurns>=2||Math.abs(shakeAngle)>4.5))beginDizzy(now);
      }else if(dt>=.28){shakeEnergy=0;shakeTurns=0;shakeAngle=0;dragVector=null;}
    }
    if(active)dragLast={x,y,t:now};
    else{dragLast=null;dragVector=null;shakeEnergy=0;shakeTurns=0;shakeAngle=0;}
    dragActive=!!active;dragX=x;dragY=y;
  };
  const smooth=x=>{const a=Math.max(0,Math.min(1,x));return a*a*(3-2*a);};
  const envelope=(p,edge=.22)=>smooth(p/edge)*smooth((1-p)/edge);
  const random=(a,b)=>a+Math.random()*(b-a);
  const faceValues=new Map();
  const face=(key,value,dt)=>{
    const expr=avatar.expressionManager;
    if(!expr?.getExpression(key))return;
    const old=faceValues.get(key)||0;
    const next=old+(Math.max(0,Math.min(1,value))-old)*(1-Math.exp(-dt*(key.startsWith('blink')?32:15)));
    faceValues.set(key,next);expr.setValue(key,next);
  };
  let previous = performance.now();
  window.yukiRuntimeReady=true;
  status.remove(); stageEvent({type:'ready',kind:'vrm'});
  renderer.setAnimationLoop(now => {
    if(stage&&now-previous<30)return;
    const t = now/1000, dt = Math.min((now-previous)/1000,.06);
    previous = now;
    restoreMotionBase();
    for(const axes of targets.values()) for(const axis in axes) axes[axis]=0;
    const u = Math.min(1, Math.max(0, (t-started)/2));
    const pulse = Math.sin(Math.PI*u);
    const wave = taps%3 === 1 ? pulse : 0, bow = taps%3 === 2 ? pulse : 0;
    const turn = taps%3 === 0 && pulse > .001 ? 2*Math.PI*u*u*(3-2*u) : 0;
    const dizzyAge=t-dizzyStart;
    const dizzyActive=t<dizzyUntil;
    const dizzyTarget=dizzyActive?smooth(dizzyAge/.35)*smooth((dizzyUntil-t)/.85):0;
    dizzyWeight+=(dizzyTarget-dizzyWeight)*(1-Math.exp(-dt*9));
    const dizzySeat=smooth((dizzyAge-.55)/.85)*smooth((dizzyUntil-t)/1.0)*dizzyWeight;
    const blend=Math.min(1,dt*5);
    listenWeight += ((phase==='listening'?1:0)-listenWeight)*blend;
    thinkWeight += ((phase==='thinking'?1:0)-thinkWeight)*blend;
    speakWeight += ((phase==='speaking'?1:0)-speakWeight)*blend;
    walkWeight+=((walking&&phase==='idle'?1:0)-walkWeight)*blend;
    sit+=((phase==='searching'?1:0)-sit)*blend;
    gait+=dt*6.28*walkWeight*Math.max(.55,Math.min(1.5,walkSpeed/58));
    const stride=Math.sin(gait)*walkWeight;
    desk.visible=sit>.08;
    avatar.scene.position.y=origin.y-size.y*.15*sit+size.y*.012*Math.abs(Math.sin(gait))*walkWeight*(1-motionWeight);
    const sway = Math.sin(t*.85);
    const engaged=Math.max(listenWeight,thinkWeight,speakWeight);
    const yaw = direction*(Math.PI/2)*walkWeight + .18*Math.sin(t*.44)*(1-engaged)*(1-walkWeight)*(1-sit);
    let commandedTurn=0;
    if(stage&&stageTurnStart>-90){const progress=Math.min(1,Math.max(0,(t-stageTurnStart)/1.7));commandedTurn=stageTurnAngle*progress*progress*(3-2*progress);if(progress===1){stageTurnOffset+=stageTurnAngle;stageTurnStart=-100;commandedTurn=0;}}
    avatar.scene.rotation.y += (facing+yaw+turn+stageTurnOffset+commandedTurn-avatar.scene.rotation.y)*Math.min(1,dt*7);
    // Deliberate, irregular conversational gestures rather than looping both arms.
    if(speakWeight>.15 && t>=nextGesture){
      gestureStart=t;nextGesture=t+random(1.7,3.8);
      gestureSide=Math.random()<.5?-1:1;gestureType=Math.floor(Math.random()*3);
    }
    const gesturePulse=envelope((t-gestureStart)/1.65)*speakWeight;
    const gesture=.07*speakWeight+.10*gesturePulse;
    pose('leftUpperArm','z',left*(1.32+.035*sway-.15*listenWeight-gesture-.35*sit));
    pose('rightUpperArm','z',right*(1.32-2.38*wave-.20*thinkWeight-gesture-.35*sit));
    pose('leftLowerArm','z',left*(-.15*listenWeight-.32*speakWeight));
    pose('rightLowerArm','z',right*(-.66*wave+.34*wave*Math.sin(t*16)-.28*listenWeight-.45*thinkWeight-.23*speakWeight));
    pose('leftUpperArm','x',.32*stride-.65*sit); pose('rightUpperArm','x',-.32*stride-.65*sit);
    pose('leftLowerArm','x',-.22*walkWeight-.68*sit);pose('rightLowerArm','x',-.22*walkWeight-.68*sit);
    pose('leftHand','x',sit*.11*Math.sin(t*16));pose('rightHand','x',sit*.11*Math.sin(t*18+1));
    pose('spine','x',.025*Math.sin(t*1.7)+.25*bow+.05*walkWeight+.18*sit);
    pose('hips','z',.02*sway+.035*stride);pose('hips','y',.08*stride);pose('chest','y',.06*sway-.12*stride);
    pose('head','x',.07*Math.sin(t*.7)+.17*bow+listenWeight*.11*Math.sin(t*2.2)-.08*thinkWeight);
    pose('head','z',.08*sway+.12*wave+.13*listenWeight+.14*thinkWeight);
    pose('head','y',.08*thinkWeight*Math.sin(t*1.3)+.06*speakWeight*Math.sin(t*1.9));
    pose('leftUpperLeg','x',.42*stride-1.28*sit);pose('rightUpperLeg','x',-.42*stride-1.28*sit);
    pose('leftLowerLeg','x',.62*Math.max(0,-stride)+1.25*sit);
    pose('rightLowerLeg','x',.62*Math.max(0,stride)+1.25*sit);
    pose('leftFoot','x',.15*stride);pose('rightFoot','x',-.15*stride);
    add('leftUpperArm','z',-left*gesturePulse*(gestureSide===-1?.48:.10));
    add('rightUpperArm','z',-right*gesturePulse*(gestureSide===1?.48:.10));
    add('leftLowerArm','z',-left*gesturePulse*(gestureSide===-1?.42:.05));
    add('rightLowerArm','z',-right*gesturePulse*(gestureSide===1?.42:.05));
    add('leftUpperArm','x',-.30*gesturePulse*(gestureSide===-1?1:.2));
    add('rightUpperArm','x',-.30*gesturePulse*(gestureSide===1?1:.2));
    add('head','x',.10*gesturePulse*(gestureType===0?1:0));
    add('chest','y',.13*gesturePulse*gestureSide);
    const elapsed=t-emotionStart;
    const held=elapsed<(durations[reaction]||0)||t<emotionHoldUntil||(phase==='speaking'&&elapsed<30);
    const desired=held && !dizzyActive && sit<.1 ? reaction:'neutral';
    if(desired!=='neutral'&&['angry','love','caring','shy','sad','cry'].includes(desired)) walking=false;
    if(desired!==currentEmotion && emotionWeight<.08) currentEmotion=desired;
    emotionWeight+=((desired===currentEmotion && desired!=='neutral'?(.65+.35*emotionIntensity):0)-emotionWeight)*Math.min(1,dt*4);
    const e=name=>currentEmotion===name?emotionWeight:0;
    const joy=e('happy')+e('excited'), grief=e('sad')+e('cry'), affection=e('love')+e('shy'), care=e('caring');
    const rest=e('sleep')+e('sleepy'), dance=e('dance'), laugh=e('laugh'), fear=e('scared');
    const anger=e('angry'), wonder=e('confused')+e('thinking'), waveEmotion=e('greeting')+e('goodbye');
    const danceStyle=Math.floor(Math.max(0,elapsed)/5)%3;
    const beat=Math.sin(elapsed*(danceStyle===1?7:5)), fast=Math.sin(elapsed*10);
    const idle=Math.max(0,1-emotionWeight-engaged-walkWeight-sit);
    const free=phase==='idle'&&!walking&&!dragActive&&!dizzyActive&&desired==='neutral'&&emotionWeight<.12;
    if(!free){idleSince=t;nextAction=Math.max(nextAction,t+1.4);}
    if(free && t>=nextAction){
      const choices=idleActions.filter(a=>a!==lastAction);
      action=choices[Math.floor(Math.random()*choices.length)];lastAction=action;
      actionStart=t;actionLength=random(2.4,4.8);
      nextAction=t+actionLength+random(2.0,5.2);
    }
    const p=(t-actionStart)/actionLength;
    const act=envelope(p)*idle;
    const i=name=>action===name?act:0;
    const stretch=i('stretch'), hair=i('hair'), hands=i('hands'), shift=i('shift');
    const nod=i('nod'), check=i('check'), idleWave=i('wave'), yawn=i('yawn'), look=i('look'), rock=i('sway');
    const breath=Math.sin(t*2*Math.PI/4.3);
    const balance=.065*Math.sin(t*.66)*idle+.13*shift+.065*rock*Math.sin(t*2.4);
    add('hips','z',balance);add('spine','z',-balance*.72);
    add('chest','x',-.019*breath-.08*stretch+.09*yawn);
    add('spine','x',-.10*stretch+.08*check);
    add('leftShoulder','z',-left*(.065*stretch+.012*breath));
    add('rightShoulder','z',-right*(.065*stretch+.012*breath));
    add('leftUpperArm','z',-left*(1.25*stretch+.33*hands+.28*rock));
    add('rightUpperArm','z',-right*(1.25*stretch+.88*hair+.35*hands+1.55*idleWave+.68*yawn));
    add('rightLowerArm','z',-right*(.95*hair+.58*hands+.55*idleWave+.85*yawn));
    add('leftLowerArm','z',-left*.68*hands);
    add('rightUpperArm','x',-.45*hair-.48*yawn-.35*hands);
    add('leftUpperArm','x',-.35*hands);
    add('rightHand','x',.25*hair+.18*idleWave*Math.sin(t*13));
    add('rightHand','z',right*.27*idleWave*Math.sin(t*11));
    add('head','z',.15*hair+.18*look-.08*shift);
    add('head','x',.20*check+.11*nod*Math.sin(t*7)-.12*stretch+.12*yawn);
    add('head','y',.26*look*Math.sin(p*Math.PI*2)+.13*check);
    add('leftUpperLeg','x',-.09*shift-.06*rock);
    add('rightUpperLeg','x',-.06*rock);
    add('leftLowerLeg','x',.16*shift+.09*rock);
    add('rightLowerLeg','x',.09*rock);
    avatar.scene.position.y+=size.y*(.004*breath*idle-.009*shift);
    if(t>=nextGaze){
      targetGazeX=random(-.16,.16);targetGazeY=random(-.07,.08);
      nextGaze=t+random(1.3,3.9);
    }
    const gazeBlend=1-Math.exp(-dt*6);
    gazeX+=((idle*targetGazeX+.20*look*Math.sin(p*5))-gazeX)*gazeBlend;
    gazeY+=((idle*targetGazeY+.13*check)-gazeY)*gazeBlend;
    add('head','y',gazeX*.55);add('head','x',gazeY*.6);
    dragWeight+=((dragActive?1:0)-dragWeight)*(1-Math.exp(-dt*7));
    add('spine','z',-.18*dragX*dragWeight);
    add('head','z',.12*dragX*dragWeight);
    add('leftUpperArm','z',-left*.46*dragWeight);
    add('rightUpperArm','z',-right*.46*dragWeight);
    add('leftUpperLeg','x',.24*dragWeight*Math.sin(t*7));
    add('rightUpperLeg','x',-.24*dragWeight*Math.sin(t*7));
    add('head','x',.12*dragY*dragWeight);
    // Apply finger curls on normalized VRM joints only when available.
    for(const side of ['left','right']){
      for(const finger of ['Index','Middle','Ring','Little']){
        const curl=.12+.32*anger+.24*grief+.20*affection+.12*rest+.10*dance;
        for(const joint of ['Proximal','Intermediate','Distal']){
          pose(side+finger+joint,'z',(side==='left'?1:-1)*curl*(joint==='Proximal'?1:.75));
        }
      }
    }
    add('head','x',.30*grief+.25*rest-.14*joy-.16*e('surprised'));
    add('head','z',.22*affection+.20*wonder+.13*rest+.08*dance*beat);
    add('spine','x',.18*grief+.20*rest-.09*anger+.10*laugh*fast);
    add('hips','z',.12*dance*beat+.05*e('bored')*Math.sin(t));
    add('chest','y',.22*dance*beat+.12*e('bored')*Math.sin(t*1.3));
    add('leftUpperArm','z',left*(-.8*joy-.55*affection-.35*fear-.8*dance*(.7+.3*beat)-.25*anger));
    add('rightUpperArm','z',right*(-.8*joy-.55*affection-.35*fear-.8*dance*(.7-.3*beat)-1.8*waveEmotion-.45*wonder));
    add('leftLowerArm','z',left*(-.65*affection-.65*anger-.65*fear-.35*dance*beat));
    add('rightLowerArm','z',right*(-.65*affection-.65*anger-.65*fear-.7*wonder-.8*e('cry')-.55*waveEmotion+.35*waveEmotion*fast+.35*dance*beat));
    add('leftUpperArm','x',-.5*affection-.35*anger-.45*fear-.4*dance*beat);
    add('rightUpperArm','x',-.5*affection-.35*anger-.45*fear+.4*dance*beat-.4*e('cry'));
    add('leftUpperLeg','x',.22*dance*beat-.12*joy);
    add('rightUpperLeg','x',-.22*dance*beat-.12*joy);
    add('hips','y',.18*dance*Math.sin(elapsed*3));
    add('leftUpperArm','x',.25*dance*(danceStyle===2?fast:0));
    add('rightUpperArm','x',-.25*dance*(danceStyle===2?fast:0));
    add('leftLowerLeg','x',.28*dance*Math.max(0,-beat)+.2*joy);
    add('rightLowerLeg','x',.28*dance*Math.max(0,beat)+.2*joy);
    avatar.scene.position.y+=size.y*(.025*joy*Math.abs(beat)+.018*dance*Math.abs(beat)+.005*fear*fast);
    if(t>=nextBlink){blinkStart=t;blinkLength=random(.13,.23);nextBlink=t+random(2.1,6.1);}
    const blinkP=(t-blinkStart)/blinkLength;
    const blink=blinkP>=0&&blinkP<=1?Math.sin(Math.PI*blinkP):0;
    const expression=(key,value)=>face(key,value,dt);
    expression('blink',Math.max(rest*.92,laugh*.65,yawn*.6,blink));
    expression('lookLeft',Math.max(0,-gazeX)*2*(1-rest));
    expression('lookRight',Math.max(0,gazeX)*2*(1-rest));
    expression('lookUp',Math.max(0,-gazeY)*2*(1-rest));
    expression('lookDown',Math.max(0,gazeY)*2*(1-rest));
    expression('happy',.12*(1-emotionWeight)+.58*pulse+.65*joy+.65*affection+.8*laugh+.5*dance+.3*idleWave+.12*nod);
    expression('sad',.85*grief+.25*fear);
    expression('angry',anger);
    expression('happy',(.12*(1-emotionWeight)+.58*pulse+.65*joy+.8*affection+.8*laugh+.5*dance+.3*idleWave+.12*nod)*(1-anger));
    expression('surprised',.9*e('surprised')+.5*fear+.25*wonder);
    expression('relaxed',.28*listenWeight+.6*rest+.25*affection);
    for(const key of ['blush','Blush']) expression(key,.8*affection);
    for(const key of ['tear','tears','Tears']) expression(key,.85*e('cry'));
    const syllable=Math.max(0,Math.sin(t*12)+.45*Math.sin(t*19.3))*.40*speakWeight;
    expression('aa',syllable+.35*laugh*Math.abs(fast)+.25*e('sleepy')*Math.max(0,beat)+.65*yawn);
    expression('ih',speakWeight*.25*Math.max(0,Math.sin(t*9.1+2)));
    expression('ee',speakWeight*.24*Math.max(0,Math.sin(t*6.3+1)));
    expression('ou',speakWeight*.22*Math.max(0,Math.sin(t*8.3+4)));
    expression('oh',speakWeight*.18*Math.abs(Math.sin(t*7.2))+.4*e('surprised'));
    // Priority reaction: wobble -> lower into a seated pose -> steady
    // the head with one hand -> stand up gradually. Override idle/mocap.
    if(dizzyWeight>.005){
      const d=dizzyWeight, seat=dizzySeat;
      const wobble=Math.sin(dizzyAge*7.3)*d*(1-.55*seat);
      const blendPose=(name,axis,value,weight)=>{
        const b=bone(name);if(!b)return;
        const original=targets.get(b)?.[axis]||0;
        pose(name,axis,original+(value-original)*weight);
      };
      blendPose('head','z',.25*wobble,d);
      blendPose('head','x',.17+.13*Math.cos(dizzyAge*6),d);
      blendPose('head','y',.16*Math.sin(dizzyAge*6),d);
      blendPose('spine','z',-.12*wobble,d);
      blendPose('spine','x',.19,seat);
      blendPose('hips','x',-.13,seat);
      for(const side of ['left','right']){
        const sign=side==='left'?left:right;
        blendPose(side+'UpperLeg','x',-1.38,seat);
        blendPose(side+'UpperLeg','z',sign*.20,seat);
        blendPose(side+'LowerLeg','x',.70,seat);
        blendPose(side+'Foot','x',-.32,seat);
      }
      blendPose('leftUpperArm','z',left*.55,d);
      blendPose('leftUpperArm','x',-.35,d);
      blendPose('leftLowerArm','z',left*-.75,d);
      blendPose('rightUpperArm','z',right*-.38,d);
      blendPose('rightUpperArm','x',-.45,d);
      blendPose('rightLowerArm','z',right*-1.35,d);
      blendPose('rightLowerArm','x',-.30,d);
      avatar.scene.position.y-=size.y*.35*seat;
      desk.visible=false;
      avatar.scene.rotation.y+=(facing-avatar.scene.rotation.y)*Math.min(1,dt*10)*d;
      expression('happy',.02);expression('angry',0);
      expression('surprised',.65*d*(1-seat));
      expression('sad',.32*d);expression('blink',d*(.38+.38*Math.abs(Math.sin(dizzyAge*4))));
      expression('oh',.46*d*(1-seat));expression('aa',.18*d);
      for(const key of ['dizzy','Dizzy','spiral','Spiral'])expression(key,d);
      expression('lookLeft',Math.max(0,Math.sin(dizzyAge*6))*d);
      expression('lookRight',Math.max(0,-Math.sin(dizzyAge*6))*d);
    }else{
      for(const key of ['dizzy','Dizzy','spiral','Spiral'])expression(key,0);
    }
    if(dizzyAge>3.9&&dizzyAge<4.8)dizzyCaption.textContent='Thoda ruk jao… 😵';
    if(!dizzyActive)dizzyCaption.style.display='none';
    // Make signature poses obvious even on VRMs with no facial morphs.
    if(anger>.01){
      pose('leftUpperArm','z',left*(1.05-.12*Math.sin(t*3)));
      pose('rightUpperArm','z',right*(1.05+.12*Math.sin(t*3)));
      pose('leftLowerArm','z',left*-.95);pose('rightLowerArm','z',right*-.95);
      pose('leftUpperArm','x',-.20);pose('rightUpperArm','x',-.20);
      add('head','x',.22*anger);add('head','z',.16*anger*Math.sin(t*3));
      add('spine','x',.13*anger);
    }
    if(affection>.01){
      // A warm hand-to-heart gesture, a head tilt and a small leaning bow.
      pose('rightUpperArm','z',right*.48);pose('rightUpperArm','x',-.65);
      pose('rightLowerArm','z',right*-1.12);pose('rightLowerArm','x',-.65);
      pose('leftUpperArm','z',left*.85);pose('leftUpperArm','x',-.46);
      pose('leftLowerArm','z',left*-.73);pose('leftLowerArm','x',-.40);
      add('head','z',.18*affection);add('head','x',.09*affection);
      add('spine','x',.09*affection);
    }
    if(care>.01){
      // Distinct supportive gesture: open palm, gentle nod, softer gaze.
      pose('leftUpperArm','z',left*1.05);pose('leftUpperArm','x',-.28);
      pose('leftLowerArm','z',left*-.46);pose('leftLowerArm','x',-.42);
      pose('rightUpperArm','z',right*.76);pose('rightUpperArm','x',-.55);
      pose('rightLowerArm','z',right*-.68);pose('rightLowerArm','x',-.38);
      add('head','z',.13*care);add('head','x',(.10+.06*Math.sin(t*2.4))*care);
      add('spine','x',.05*care);
      expression('happy',.55*care);expression('relaxed',.5*care);
      expression('sad',.10*care);
    }
    const touchAge=stageTouch?t-stageTouch.start:Infinity;
    const touchActive=stage&&touchAge>=0&&touchAge<2.15;
    if(touchActive)stageGesture(stageTouch.part,stageTouch.side,touchAge,pose,add,expression);
    else if(stageTouch&&touchAge>=2.15)stageTouch=null;
    applyPose(dt);
    let motion='', motionId='', once=false;
    const emotes={happy:'rb-happy',excited:'rb-happy-2',sad:'rb-sad',cry:'rb-sad',angry:'rb-angry',laugh:'rb-laugh',greeting:'rb-wave',goodbye:'rb-wave',confused:'rb-shrug',thinking:'rb-think-2',surprised:'rb-shrug',love:'rb-happy',shy:'rb-relaxed',bored:'relaxed'};
    const expressive=['angry','love','caring','shy','sad','cry'].includes(desired)||(['angry','love','caring','shy','sad','cry'].includes(currentEmotion)&&emotionWeight>.05);
    if(!touchActive&&!dragActive&&!dizzyActive&&dizzyWeight<.05&&sit<.08&&pulse<.1&&!expressive){
      if(walking){
        motion='world-walk';
        // Forward walk, with root yaw following the screen travel direction.
      }else if(desired!=='neutral'&&emotes[desired]){
        motion=emotes[desired];once=true;
        if(clips.has(motion)&&elapsed>clips.get(motion).duration+.35){
          motion=phase==='speaking'?'rb-idle-talking':'rb-idle';once=false;
        }
        motionId=motion+':'+emotionStart;
      }else if(desired!=='neutral'){
        // Sleep and dance retain the dedicated procedural movement.
      }else if(phase==='speaking'){
        motion='rb-idle-talking';
      }else if(phase==='listening'){
        motion='rb-listen';
      }else if(phase==='thinking'){
        motion='rb-think';
      }else if(phase==='idle'){
        if(t>=idleVariantAt){idleVariant=(idleVariant+1)%3;idleVariantAt=t+random(9,15);}
        motion=['rb-idle','rb-idle-2','rb-idle-3'][idleVariant];
        if(action==='nod'&&act>.15){motion='rb-nod';motionId=motion+':'+actionStart;once=true;}
        if(action==='wave'&&act>.15){motion='rb-wave';motionId=motion+':'+actionStart;once=true;}
        if(action==='hair'&&act>.15){motion='rb-think-2';motionId=motion+':'+actionStart;once=true;}
      }
    }
    updateMotion(t,dt,motion,motionId||motion,once);
    avatar.update(dt);
    const moodKey=anger>.08?'angry':e('love')>.08?'love':care>.08?'caring':e('shy')>.08?'shy':grief>.08?'sad':'';
    moodFX.visible=!!moodKey&&!dizzyActive;
    if(moodFX.visible){
      const head=avatar.humanoid.getRawBoneNode('head')||bone('head');
      avatar.scene.updateMatrixWorld(true);
      if(head)head.getWorldPosition(moodFX.position);
      else moodFX.position.set(center.x,box.max.y-size.y*.12,center.z);
      moodFX.position.z+=size.y*.12;
      for(const [name,sprites] of Object.entries(marks))sprites.forEach((sprite,i)=>{
        sprite.visible=name===moodKey;
        if(!sprite.visible)return;
        const sign=i%2===0?1:-1, float=(Math.sin(t*3+i)+1)*.015;
        sprite.position.set(sign*size.y*(.095+i*.022),size.y*(.10+float+(i===2?.05:0)),0);
        const scale=size.y*(name==='angry'?.092:.075)*(1+.13*Math.sin(t*5+i));
        sprite.scale.set(scale,scale,1);sprite.material.opacity=emotionWeight;
      });
    }
    // Head-anchored orbiting anime stars remain visible as she sits down.
    dizzyFX.visible=dizzyWeight>.02;
    if(dizzyFX.visible){
      const head=avatar.humanoid.getRawBoneNode('head')||bone('head');
      avatar.scene.updateMatrixWorld(true);
      if(head)head.getWorldPosition(dizzyFX.position);
      else dizzyFX.position.set(center.x,box.max.y-size.y*.1,center.z);
      dizzyFX.position.y+=size.y*.125;
      dizzyFX.position.z+=size.y*.04;
      const orbit=dizzyAge*4.5;
      for(let i=0;i<2;i++){
        dizzyFX.children[i].rotation.z=orbit*(i?-.7:1)+i*Math.PI;
        ringMaterials[i].opacity=dizzyWeight*.85;
      }
      dizzyStars.forEach((star,i)=>{
        const angle=orbit+i*2*Math.PI/dizzyStars.length;
        const radius=size.y*.135;
        star.position.set(Math.cos(angle)*radius,Math.sin(angle)*size.y*.035,Math.sin(angle)*radius*.56);
        star.quaternion.copy(camera.quaternion);
        star.rotateZ(angle*.6);
        star.scale.setScalar(.8+.22*Math.sin(angle*2));
        star.material.opacity=dizzyWeight*(.72+.28*Math.cos(angle));
      });
    }
    orbit?.update(); renderer.render(scene,camera);
  });
  }
} catch { status.textContent = 'अवतार नहीं खुल पाया। VRM या GLB फ़ाइल फिर चुनें।'; stageEvent({type:'error'}); }
