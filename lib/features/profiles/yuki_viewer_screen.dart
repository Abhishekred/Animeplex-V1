import 'dart:convert';
import 'package:file_picker/file_picker.dart';
import 'package:flutter/material.dart';
import 'package:webview_flutter/webview_flutter.dart';

class YukiViewerScreen extends StatefulWidget {
  const YukiViewerScreen({super.key});
  @override
  State<YukiViewerScreen> createState() => _YukiViewerScreenState();
}

class _YukiViewerScreenState extends State<YukiViewerScreen> {
  WebViewController? _controller;
  bool _busy = false;
  String? _error;
  String? _name;

  Future<void> _pick() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final result = await FilePicker.platform.pickFiles(
        type: FileType.custom, allowedExtensions: ['vrm'], withData: true);
      if (result == null || !mounted) return;
      final file = result.files.single;
      final bytes = file.bytes;
      if (bytes == null || bytes.length < 12 || bytes.length > 100 * 1024 * 1024 ||
          ascii.decode(bytes.take(4).toList(), allowInvalid: true) != 'glTF') {
        throw const FormatException('Select a valid VRM file under 100 MB.');
      }
      final controller = WebViewController()
        ..setJavaScriptMode(JavaScriptMode.unrestricted)
        ..setBackgroundColor(const Color(0xff141419))
        ..addJavaScriptChannel('YukiStatus', onMessageReceived: (message) {
          if (mounted) setState(() { _error = message.message == 'ready' ? null : message.message; });
        });
      await controller.loadHtmlString(_viewer.replaceFirst('__MODEL__', base64Encode(bytes)));
      if (!mounted) return;
      setState(() { _controller = controller; _name = file.name; });
    } catch (e) {
      if (mounted) setState(() => _error = e.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Yuki'), actions: [
      IconButton(tooltip: 'Reset camera', onPressed: _controller == null ? null :
        () => _controller!.runJavaScript('window.resetCamera?.()'), icon: const Icon(Icons.center_focus_strong)),
    ]),
    body: SafeArea(child: Column(children: [
      Expanded(child: _controller == null
        ? const Center(child: Text('Select a local VRM character'))
        : WebViewWidget(controller: _controller!)),
      if (_error != null) Padding(padding: const EdgeInsets.all(12), child: Text(_error!)),
      if (_name != null) Text(_name!, maxLines: 1, overflow: TextOverflow.ellipsis),
      const Padding(padding: EdgeInsets.all(8), child: Text('Drag to rotate • Pinch to zoom • Two fingers to pan')),
      Wrap(spacing: 8, children: [
        for (final expression in ['neutral', 'happy', 'angry', 'sad', 'surprised'])
          TextButton(onPressed: _controller == null ? null : () =>
            _controller!.runJavaScript('window.setExpression?.("$expression")'), child: Text(expression)),
      ]),
      Padding(padding: const EdgeInsets.all(12), child: FilledButton.icon(
        onPressed: _busy ? null : _pick, icon: const Icon(Icons.folder_open),
        label: Text(_busy ? 'Loading…' : 'Select VRM'))),
    ])),
  );
}

const _viewer = r'''
<!doctype html><html><head><meta name="viewport" content="width=device-width,initial-scale=1,user-scalable=no">
<style>body{margin:0;background:#141419;overflow:hidden}canvas{display:block;touch-action:none}#status{position:absolute;color:white;font:14px sans-serif;top:12px;left:12px;pointer-events:none}</style>
<script type="importmap">{"imports":{"three":"https://cdn.jsdelivr.net/npm/three@0.169.0/build/three.module.js","three/addons/":"https://cdn.jsdelivr.net/npm/three@0.169.0/examples/jsm/","@pixiv/three-vrm":"https://cdn.jsdelivr.net/npm/@pixiv/three-vrm@3.2.0/lib/three-vrm.module.js"}}</script>
</head><body><div id="status">Loading character…</div><script type="module">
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
try {
const bytes=Uint8Array.from(atob('__MODEL__'),c=>c.charCodeAt(0));
const gltf=await loader.parseAsync(bytes.buffer,'');vrm=gltf.userData.vrm;if(!vrm)throw Error('File is not a VRM character');
VRMUtils.rotateVRM0(vrm);scene.add(vrm.scene);
const bounds=new THREE.Box3().setFromObject(vrm.scene);bounds.getCenter(center);distance=Math.max(.5,bounds.getSize(new THREE.Vector3()).length()*1.45);window.resetCamera();
status.textContent='';window.YukiStatus?.postMessage('ready');
}catch(e){status.textContent=String(e);window.YukiStatus?.postMessage(String(e));}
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
</script></body></html>
''';
