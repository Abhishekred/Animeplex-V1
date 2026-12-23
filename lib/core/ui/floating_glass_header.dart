import 'package:flutter/material.dart';
import 'frosted_surface.dart';

/// Reusable accessible action chrome for our existing settings layout.
class FloatingGlassCircleButton extends StatelessWidget {
  const FloatingGlassCircleButton({super.key, required this.icon, required this.tooltip, required this.onPressed, this.iconColor});
  final IconData icon;
  final String tooltip;
  final VoidCallback onPressed;
  final Color? iconColor;

  @override
  Widget build(BuildContext context) => Tooltip(
    message: tooltip,
    excludeFromSemantics: true,
    child: Semantics(
      button: true,
      label: tooltip,
      onTap: onPressed,
      child: ExcludeSemantics(
        child: IconButton(
          icon: Icon(icon, size: 20, color: iconColor),
          onPressed: onPressed,
          constraints: const BoxConstraints(minWidth: 44, minHeight: 44),
        ),
      ),
    ),
  );
}

class FloatingGlassActionGroup extends StatelessWidget {
  const FloatingGlassActionGroup({super.key, required this.children});
  final List<Widget> children;

  @override
  Widget build(BuildContext context) {
    if (children.isEmpty) return const SizedBox.shrink();
    return FakeFrost(
      borderRadius: BorderRadius.circular(28),
      opacity: .30,
      blur: true,
      padding: const EdgeInsets.symmetric(horizontal: 3),
      child: Material(
        color: Colors.transparent,
        child: Row(mainAxisSize: MainAxisSize.min, children: children),
      ),
    );
  }
}
