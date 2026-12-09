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
      final file = await FilePicker.pickFile(
        type: FileType.custom, allowedExtensions: ['vrm']);
      if (file == null || !mounted) return;
      final bytes = await file.readAsBytes();
      if (bytes.length < 12 || bytes.length > 100 * 1024 * 1024 ||
          ascii.decode(bytes.take(4).toList(), allowInvalid: true) != 'glTF') {
        throw const FormatException('Select a valid VRM file under 100 MB.');
      }
      final encoded = base64Encode(bytes);
      late final WebViewController controller;
      controller = WebViewController()
        ..setJavaScriptMode(JavaScriptMode.unrestricted)
        ..setBackgroundColor(const Color(0xff141419))
        ..addJavaScriptChannel('YukiStatus', onMessageReceived: (message) async {
          if (!mounted || _controller != controller) return;
          if (message.message == 'renderer-ready') {
            try {
              for (var i = 0; i < encoded.length; i += 128 * 1024) {
                if (!mounted || _controller != controller) return;
                final end = (i + 128 * 1024).clamp(0, encoded.length).toInt();
                await controller.runJavaScript('window.modelParts.push(${jsonEncode(encoded.substring(i, end))})');
              }
              await controller.runJavaScript('window.loadModel()');
            } catch (e) { if (mounted) setState(() => _error = e.toString()); }
          } else { setState(() => _error = message.message == 'ready' ? null : message.message); }
        });
      if (!mounted) return;
      setState(() { _controller = controller; _name = file.name; });
      await controller.loadRequest(Uri.parse('file:///android_asset/yuki/viewer.html'));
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
        : WebViewWidget(key: ObjectKey(_controller), controller: _controller!)),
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

