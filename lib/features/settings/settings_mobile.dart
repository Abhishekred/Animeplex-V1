import 'package:flutter/material.dart';
import '../../core/privacy/incognito_mode.dart';
import '../../core/theme/app_colors.dart';
import '../../core/ui/floating_glass_header.dart';

/// The phone search row remains in the custom settings hub; these actions
/// provide the upstream shortcut and focus behavior without replacing the hub.
class SettingsMobileIncognitoAction extends StatelessWidget {
  const SettingsMobileIncognitoAction({super.key, required this.label, required this.onLabel, required this.offLabel});
  final String label;
  final String onLabel;
  final String offLabel;

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<bool>(
    valueListenable: IncognitoMode.notifier,
    builder: (_, enabled, _) => FloatingGlassCircleButton(
      key: const ValueKey('settings-incognito-button'),
      tooltip: '$label · ${enabled ? onLabel : offLabel}',
      icon: enabled ? Icons.visibility_off_rounded : Icons.visibility_off_outlined,
      iconColor: enabled ? AppColors.accent : null,
      onPressed: () => IncognitoMode.set(!enabled),
    ),
  );
}

class SettingsMobileSearchAction extends StatelessWidget {
  const SettingsMobileSearchAction({super.key, required this.onPressed, required this.label});
  final VoidCallback onPressed;
  final String label;

  @override
  Widget build(BuildContext context) => FloatingGlassCircleButton(
    key: const ValueKey('settings-search-button'),
    tooltip: label,
    icon: Icons.search_rounded,
    iconColor: AppColors.textTertiary,
    onPressed: onPressed,
  );
}
