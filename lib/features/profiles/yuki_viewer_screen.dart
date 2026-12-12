import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';
import 'package:path_provider/path_provider.dart';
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
  bool _isGlb = false;

  @override
  void initState() {
    super.initState();
    _restore();
  }

  Future<Directory> _storage() async {
    final root = await getApplicationSupportDirectory();
    return Directory('${root.path}/profile_yuki')..createSync(recursive: true);
  }

  Future<void> _restore() async {
    setState(() => _busy = true);
    try {
      final dir = await _storage();
      final modern = File('${dir.path}/selected.glb');
      final model = await modern.exists() ? modern : File('${dir.path}/selected.vrm');
      final name = File('${dir.path}/name.txt');
      if (await model.exists()) {
        final bytes = await model.readAsBytes();
        final label = await name.exists() ? await name.readAsString() : 'selected.vrm';
        if (mounted) await _load(bytes, label);
      }
    } catch (e) {
      if (mounted) setState(() => _error = e.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _pick() async {
    if (_busy) return;
    setState(() { _busy = true; _error = null; });
    try {
      final file = await FilePicker.pickFile(
        type: FileType.custom, allowedExtensions: ['vrm', 'glb']);
      if (file == null || !mounted) return;
      final bytes = await file.readAsBytes();
      if (bytes.length < 12 || bytes.length > 100 * 1024 * 1024 ||
          ascii.decode(bytes.take(4).toList(), allowInvalid: true) != 'glTF' ||
          ByteData.sublistView(bytes).getUint32(4, Endian.little) != 2 ||
          ByteData.sublistView(bytes).getUint32(8, Endian.little) != bytes.length) {
        throw const FormatException('Select a valid VRM or GLB 2.0 file under 100 MB.');
      }
      if (mounted) await _load(bytes, file.name, persist: true);
    } catch (e) {
      if (mounted) setState(() => _error = e.toString());
    } finally {
      if (mounted) setState(() => _busy = false);
    }
  }

  Future<void> _load(Uint8List bytes, String name, {bool persist = false}) async {
      final encoded = base64Encode(bytes);
      late final WebViewController controller;
      var delivered = false;
      var completed = false;
      controller = WebViewController()
        ..setJavaScriptMode(JavaScriptMode.unrestricted)
        ..setBackgroundColor(const Color(0xff141419))
        ..addJavaScriptChannel('YukiStatus', onMessageReceived: (message) async {
          if (!mounted || _controller != controller) return;
          if (message.message == 'renderer-ready') {
            if (delivered) return;
            delivered = true;
            try {
              for (var i = 0; i < encoded.length; i += 128 * 1024) {
                if (!mounted || _controller != controller) return;
                final end = (i + 128 * 1024).clamp(0, encoded.length).toInt();
                await controller.runJavaScript('window.modelParts.push(${jsonEncode(encoded.substring(i, end))})');
              }
              await controller.runJavaScript('window.loadModel()');
            } catch (e) { if (mounted) setState(() => _error = e.toString()); }
          } else if (message.message == 'ready' || message.message == 'ready-glb') {
            if (completed) return;
            completed = true;
            setState(() { _error = null; _isGlb = message.message == 'ready-glb'; });
            if (persist) {
              try {
                final dir = await _storage();
                if (!mounted || _controller != controller) return;
                final pending = File('${dir.path}/selected.tmp');
                await pending.writeAsBytes(bytes, flush: true);
                if (!mounted || _controller != controller) { await pending.delete(); return; }
                await pending.rename('${dir.path}/selected.glb');
                await File('${dir.path}/name.txt').writeAsString(name);
              } catch (_) {
                if (mounted && _controller == controller) setState(() => _error = 'Model loaded, but could not save it.');
              }
            }
          } else { setState(() => _error = message.message); }
        });
      if (!mounted) return;
      setState(() { _controller = controller; _name = name; _isGlb = name.toLowerCase().endsWith('.glb'); });
      await controller.loadRequest(Uri.parse('file:///android_asset/yuki/viewer.html'));
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('Yuki'), actions: [
      IconButton(tooltip: 'Reset camera', onPressed: _controller == null ? null :
        () => _controller!.runJavaScript('window.resetCamera?.()'), icon: const Icon(Icons.center_focus_strong)),
    ]),
    body: SafeArea(child: Column(children: [
      Expanded(child: _controller == null
        ? const Center(child: Text('Select a local VRM character or GLB model'))
        : WebViewWidget(key: ObjectKey(_controller), controller: _controller!)),
      if (_error != null) Padding(padding: const EdgeInsets.all(12), child: Text(_error!)),
      if (_name != null) Text(_name!, maxLines: 1, overflow: TextOverflow.ellipsis),
      const Padding(padding: EdgeInsets.all(8), child: Text('Drag to rotate • Pinch to zoom • Two fingers to pan')),
      if (!_isGlb) Wrap(spacing: 8, children: [
        for (final expression in ['neutral', 'happy', 'angry', 'sad', 'surprised'])
          TextButton(onPressed: _controller == null ? null : () =>
            _controller!.runJavaScript('window.setExpression?.("$expression")'), child: Text(expression)),
      ]),
      Padding(padding: const EdgeInsets.all(12), child: FilledButton.icon(
        onPressed: _busy ? null : _pick, icon: const Icon(Icons.folder_open),
        label: Text(_busy ? 'Loading…' : 'Select VRM / GLB'))),
    ])),
  );
}

