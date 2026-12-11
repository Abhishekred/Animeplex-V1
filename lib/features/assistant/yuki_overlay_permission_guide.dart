import 'dart:async';

import 'package:flutter/material.dart';

/// The system permission is authoritative, never a local "setup done" flag.
/// Android may open the full app list rather than the app-specific settings.
class YukiOverlayPermissionGuide extends StatefulWidget {
  const YukiOverlayPermissionGuide({
    super.key,
    required this.checkPermission,
    required this.openSettings,
    required this.isCurrent,
  });

  final Future<bool> Function() checkPermission;
  final Future<void> Function() openSettings;
  final bool Function() isCurrent;

  @override
  State<YukiOverlayPermissionGuide> createState() => _YukiOverlayPermissionGuideState();
}

class _YukiOverlayPermissionGuideState extends State<YukiOverlayPermissionGuide>
    with WidgetsBindingObserver {
  bool _checking = false;
  bool _opened = false;
  bool _granted = false;
  bool _finished = false;
  bool _recheck = false;
  String? _message;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && _opened) {
      unawaited(_check());
    }
  }

  Future<void> _check() async {
    if (!mounted || _finished) return;
    if (_checking) {
      _recheck = true;
      return;
    }
    if (!widget.isCurrent()) {
      _finished = true;
      Navigator.of(context).pop(false);
      return;
    }
    setState(() { _checking = true; _message = null; });
    try {
      final granted = await widget.checkPermission();
      if (!mounted || _finished) return;
      if (!widget.isCurrent()) {
        _finished = true;
        Navigator.of(context).pop(false);
        return;
      }
      if (granted) {
        _finished = true;
        setState(() => _granted = true);
        await Future<void>.delayed(MediaQuery.disableAnimationsOf(context)
            ? Duration.zero : const Duration(milliseconds: 380));
        if (mounted && ModalRoute.of(context)?.isCurrent == true) {
          Navigator.of(context).pop(widget.isCurrent());
        }
      } else {
        setState(() => _message = 'Permission is still off. You can try again or cancel.');
      }
    } catch (_) {
      if (mounted) setState(() => _message = 'Could not check permission. Please retry.');
    } finally {
      if (mounted && !_finished) {
        setState(() => _checking = false);
        if (_recheck) {
          _recheck = false;
          unawaited(_check());
        }
      }
    }
  }

  Future<void> _open() async {
    if (_checking || _finished || !widget.isCurrent()) return;
    setState(() { _checking = true; _opened = true; _message = null; });
    try {
      await widget.openSettings();
    } catch (_) {
      if (mounted) setState(() => _message =
        'Open phone Settings → Apps → Special app access → Display over other apps.');
    } finally {
      if (mounted && !_finished) {
        setState(() => _checking = false);
        if (_recheck) {
          _recheck = false;
          unawaited(_check());
        }
      }
    }
  }

  @override
  Widget build(BuildContext context) {
    final colors = Theme.of(context).colorScheme;
    return AlertDialog(
      title: const Text('Yuki • One-time setup'),
      content: SingleChildScrollView(
        child: Column(mainAxisSize: MainAxisSize.min, crossAxisAlignment: CrossAxisAlignment.start, children: [
          Center(child: AnimatedSwitcher(
            duration: const Duration(milliseconds: 240),
            child: Icon(_granted ? Icons.check_circle_rounded : Icons.layers_rounded,
              key: ValueKey(_granted), size: 60,
              color: _granted ? Colors.green : colors.primary),
          )),
          const SizedBox(height: 16),
          if (_granted)
            const Center(child: Text('Permission granted. Starting Yuki…'))
          else ...[
            const Text('To keep Yuki visible on your home screen and other apps, Android needs permission to display over other apps.'),
            const SizedBox(height: 14),
            const _GuideStep(number: '1', text: 'Tap Grant Permission.'),
            const _GuideStep(number: '2', text: 'Select AnimePlex if an app list opens.'),
            const _GuideStep(number: '3', text: 'Turn on Allow display over other apps, then return to AnimePlex.'),
            const SizedBox(height: 10),
            Container(
              decoration: BoxDecoration(color: colors.surfaceContainerHighest, borderRadius: BorderRadius.circular(14)),
              padding: const EdgeInsets.all(12),
              child: Row(children: [
                const Expanded(child: Text('Allow display over other apps\nExample in Android Settings')),
                Icon(Icons.toggle_on_rounded, size: 40, color: colors.primary),
              ]),
            ),
            const SizedBox(height: 10),
            const Text('Yuki uses a foreground voice service with a system notification while enabled. You can turn Yuki off at any time.'),
            if (_message != null) ...[
              const SizedBox(height: 12),
              Text(_message!, style: TextStyle(color: colors.error)),
            ],
          ],
        ]),
      ),
      actions: _granted ? [] : [
        TextButton(onPressed: () {
          _finished = true;
          Navigator.of(context).pop(false);
        }, child: const Text('Cancel')),
        if (_opened) TextButton(onPressed: _checking ? null : _check,
          child: const Text('Check again')),
        FilledButton(onPressed: _checking ? null : _open,
          child: Text(_opened ? 'Open Settings' : 'Grant Permission')),
      ],
    );
  }
}

class _GuideStep extends StatelessWidget {
  const _GuideStep({required this.number, required this.text});
  final String number, text;
  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(vertical: 6),
    child: Row(crossAxisAlignment: CrossAxisAlignment.start, children: [
      CircleAvatar(radius: 12, child: Text(number, style: const TextStyle(fontSize: 12))),
      const SizedBox(width: 10),
      Expanded(child: Text(text)),
    ]),
  );
}
