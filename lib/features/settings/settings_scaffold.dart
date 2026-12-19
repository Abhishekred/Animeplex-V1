import 'package:flutter/material.dart';
import '../../core/ui/settings_widgets.dart';

/// Adapts the upstream floating-action API to AnimePlex's custom app bar.
class SettingsScaffold extends StatelessWidget {
  const SettingsScaffold({super.key, required this.title, required this.body, this.backgroundColor, this.floatingActions, this.actions});
  final String title;
  final Widget body;
  final Color? backgroundColor;
  final Widget? floatingActions;
  final List<Widget>? actions;

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: backgroundColor,
    appBar: settingsAppBar(title, floatingActions: floatingActions, actions: actions),
    body: body,
  );
}
