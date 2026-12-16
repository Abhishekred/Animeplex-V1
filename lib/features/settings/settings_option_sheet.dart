import 'package:flutter/material.dart';

class SettingsSheetOption<T> {
  const SettingsSheetOption({required this.value, required this.title});
  final T value;
  final String title;
}

class SettingsSheetSurface extends StatelessWidget {
  const SettingsSheetSurface({super.key, required this.title, this.subtitle, required this.body});
  final String title;
  final String? subtitle;
  final Widget body;

  @override
  Widget build(BuildContext context) => Material(
    borderRadius: const BorderRadius.vertical(top: Radius.circular(24)),
    clipBehavior: Clip.antiAlias,
    child: SafeArea(top: false, child: Column(mainAxisSize: MainAxisSize.min, children: [
      ListTile(title: Text(title), subtitle: subtitle == null ? null : Text(subtitle!)),
      Flexible(child: body),
    ])),
  );
}

Future<T?> showSettingsOptionSheet<T>(BuildContext context, {
  required String title, required T current, required List<SettingsSheetOption<T>> options,
}) => showModalBottomSheet<T>(
  context: context,
  builder: (context) => SettingsSheetSurface(title: title, body: ListView(
    shrinkWrap: true,
    children: [for (final option in options) ListTile(
      title: Text(option.title),
      selected: option.value == current,
      trailing: option.value == current ? const Icon(Icons.check) : null,
      onTap: () => Navigator.pop(context, option.value),
    )],
  )),
);
