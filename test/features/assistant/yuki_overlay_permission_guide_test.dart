import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/features/assistant/yuki_overlay_permission_guide.dart';

void main() {
  testWidgets('returns only after actual overlay permission is granted', (tester) async {
    bool granted = false;
    int opened = 0;
    bool? result;
    await tester.pumpWidget(MaterialApp(builder: (context, child) => MediaQuery(
      data: MediaQuery.of(context).copyWith(disableAnimations: true), child: child!), home: Builder(builder: (context) =>
      Scaffold(body: TextButton(onPressed: () async {
        result = await showDialog<bool>(context: context, builder: (_) =>
          YukiOverlayPermissionGuide(
            checkPermission: () async => granted,
            openSettings: () async { opened++; },
            isCurrent: () => true,
          ));
      }, child: const Text('Start'))))));
    await tester.tap(find.text('Start'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Grant Permission'));
    await tester.pumpAndSettle();
    expect(opened, 1);
    await tester.tap(find.text('Check again'));
    await tester.pumpAndSettle();
    expect(result, isNull);
    expect(find.textContaining('Permission is still off'), findsOneWidget);
    granted = true;
    await tester.tap(find.text('Check again'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 600));
    await tester.pumpAndSettle();
    expect(result, true);
  });
}
