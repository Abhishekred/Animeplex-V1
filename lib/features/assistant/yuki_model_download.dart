import 'dart:async';
import 'dart:io';

import 'package:crypto/crypto.dart';
import 'package:dio/dio.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:path_provider/path_provider.dart';

import '../../core/admin/admin_controls_sync.dart';

const _maxBytes = 50 * 1024 * 1024;

class YukiModelManifest {
  const YukiModelManifest(this.hash, this.bytes);
  final String hash;
  final int bytes;
  static YukiModelManifest? parse(Object? raw) {
    if (raw is! Map) return null;
    final hash = raw['sha256'];
    final bytes = raw['bytes'];
    if (hash is! String || !RegExp(r'^[a-f0-9]{64}$').hasMatch(hash) ||
        bytes is! int || bytes < 20 || bytes > _maxBytes) return null;
    return YukiModelManifest(hash, bytes);
  }
  String get url =>
      'https://iwiujqjipotwvigvaaid.supabase.co/storage/v1/object/public/animeplex-yuki-models/$hash/Yuki.vrm';
}

class YukiModelDownloadDialog extends StatefulWidget {
  const YukiModelDownloadDialog({super.key, required this.profile, required this.isCurrent, this.autoFinish = false});
  final bool autoFinish;
  final String profile;
  final bool Function() isCurrent;
  @override
  State<YukiModelDownloadDialog> createState() => _YukiModelDownloadDialogState();
}

class _YukiModelDownloadDialogState extends State<YukiModelDownloadDialog> {
  static const _channel = MethodChannel('animeplex/yuki');
  CancelToken? _cancel;
  int _received = 0, _total = 0;
  double _speed = 0;
  bool _busy = false, _done = false, _installing = false;
  String? _error;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted) unawaited(_download()); });
  }

  @override
  void dispose() {
    _cancel?.cancel();
    super.dispose();
  }

  Future<void> _download() async {
    if (_busy || !widget.isCurrent()) return;
    final cancel = CancelToken();
    _cancel = cancel;
    setState(() { _busy = true; _done = false; _error = null; _received = 0; _total = 0; _speed = 0; });
    File? pending;
    IOSink? sink;
    final dio = Dio(BaseOptions(connectTimeout: const Duration(seconds: 15),
      receiveTimeout: const Duration(seconds: 30), followRedirects: false));
    try {
      final manifest = YukiModelManifest.parse(await AdminControlsSync.fetchYukiModel(cancel));
      if (manifest == null) throw const FormatException('No Yuki model has been published yet.');
      if (!mounted || !widget.isCurrent() || cancel.isCancelled) return;
      setState(() => _total = manifest.bytes);
      final dir = await getTemporaryDirectory();
      final file = File('${dir.path}/yuki-download-${DateTime.now().microsecondsSinceEpoch}.tmp');
      pending = file;
      final response = await dio.get<ResponseBody>(manifest.url,
        cancelToken: cancel,
        options: Options(responseType: ResponseType.stream, followRedirects: false));
      final body = response.data;
      if (body == null) throw const FormatException('Empty download.');
      final length = int.tryParse(response.headers.value('content-length') ?? '');
      if (length != null && length != manifest.bytes) throw const FormatException('Model size mismatch.');
      final output = file.openWrite();
      sink = output;
      final clock = Stopwatch()..start();
      var lastMs = 0, lastBytes = 0, received = 0;
      await for (final chunk in body.stream) {
        if (cancel.isCancelled || !widget.isCurrent() || !mounted) throw const FormatException('Download cancelled.');
        received += chunk.length;
        if (received > manifest.bytes) throw const FormatException('Model exceeds published size.');
        output.add(chunk);
        final ms = clock.elapsedMilliseconds;
        if (ms - lastMs >= 200 || received == manifest.bytes) {
          final seconds = (ms - lastMs) / 1000;
          setState(() {
            _received = received;
            if (seconds > 0) _speed = (received - lastBytes) / seconds;
          });
          lastMs = ms;
          lastBytes = received;
          // Bound IO buffering while the network is faster than disk.
          await output.flush();
        }
      }
      await output.flush();
      await output.close();
      sink = null;
      if (received != manifest.bytes || (await sha256.bind(file.openRead()).first).toString() != manifest.hash) {
        throw const FormatException('Model verification failed. Retry.');
      }
      if (!mounted || cancel.isCancelled || !widget.isCurrent()) return;
      setState(() { _received = received; _installing = true; });
      await _channel.invokeMethod<void>('installDownloadedModel', {
        'profile': widget.profile, 'path': file.path, 'sha256': manifest.hash, 'bytes': manifest.bytes,
      });
      if (mounted && widget.isCurrent()) {
        setState(() => _done = true);
        if (widget.autoFinish) {
          await Future<void>.delayed(MediaQuery.disableAnimationsOf(context)
              ? Duration.zero : const Duration(milliseconds: 450));
        }
      }
    } catch (error) {
      if (mounted && !cancel.isCancelled) {
        setState(() => _error = error is FormatException ? error.message.toString() : 'Download failed. Please retry.');
      }
    } finally {
      if (sink != null) { try { await sink.close(); } catch (_) {} }
      if (pending != null) { try { await pending.delete(); } catch (_) {} }
      dio.close(force: true);
      if (mounted) {
        setState(() { _busy = false; _installing = false; });
        if (_done && widget.autoFinish && widget.isCurrent()) {
          // PopScope must first rebuild with canPop=true after installation.
          WidgetsBinding.instance.addPostFrameCallback((_) {
            if (mounted && ModalRoute.of(context)?.isCurrent == true) {
              Navigator.of(context).pop(widget.isCurrent());
            }
          });
        }
      }
    }
  }

  String _mb(num bytes) => (bytes / (1024 * 1024)).toStringAsFixed(2);
  @override
  Widget build(BuildContext context) {
    final progress = _total > 0 ? (_received / _total).clamp(0.0, 1.0).toDouble() : 0.0;
    return PopScope(canPop: !_installing, child: AlertDialog(
      title: const Text('Download Yuki'),
      content: Column(mainAxisSize: MainAxisSize.min, children: [
        AnimatedSwitcher(duration: const Duration(milliseconds: 280),
          child: Icon(_done ? Icons.check_circle_rounded : _error != null ? Icons.error_outline : Icons.downloading_rounded,
            key: ValueKey((_done, _error != null)), size: 54,
            color: _done ? Colors.green : Theme.of(context).colorScheme.primary)),
        const SizedBox(height: 18),
        if (_done) const Text('Yuki downloaded and selected')
        else if (_error != null) Text(_error!)
        else ...[
          Text(_installing ? 'Verifying and selecting Yuki…' : _total == 0 ? 'Connecting…' : '${(progress * 100).toStringAsFixed(0)}%',
            style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 23)),
          const SizedBox(height: 12),
          TweenAnimationBuilder<double>(tween: Tween(end: progress),
            duration: const Duration(milliseconds: 180),
            builder: (_, value, _) => LinearProgressIndicator(value: _total == 0 ? null : value, minHeight: 8, borderRadius: BorderRadius.circular(8))),
          const SizedBox(height: 12),
          Text('${_mb(_received)} / ${_total == 0 ? '—' : _mb(_total)} MB'),
          Text('${_mb(_speed)} MB/s'),
        ],
      ]),
      actions: [
        if (_error != null && !_busy) TextButton(onPressed: _download, child: const Text('Retry')),
        TextButton(onPressed: _installing ? null : () { _cancel?.cancel(); Navigator.of(context).pop(_done); },
          child: Text(_done || !_busy ? 'Close' : 'Cancel')),
      ],
    ));
  }
}
