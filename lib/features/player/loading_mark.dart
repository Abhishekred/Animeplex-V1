import 'package:flutter/material.dart';

class LoadingMarkPaint extends StatelessWidget {
  const LoadingMarkPaint({super.key, required this.size});
  final double size;
  @override
  Widget build(BuildContext context) => Image.asset(
    'assets/icon/app_icon.png', width: size, height: size, fit: BoxFit.contain,
  );
}
