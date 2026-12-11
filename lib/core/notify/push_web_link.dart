import 'package:url_launcher/url_launcher.dart';

/// External web links open only after an explicit notification tap.
Uri? notificationWebUri(Object? value) {
  if (value is! String || value.length > 1800 ||
      RegExp(r'[\x00-\x20\x7f]').hasMatch(value)) return null;
  final uri = Uri.tryParse(value);
  if (uri == null || uri.scheme != 'https' || !uri.hasAuthority ||
      uri.host.isEmpty || uri.userInfo.isNotEmpty) return null;
  return uri;
}

const pushLinkPrefix = 'animeplex-push-web:';

String? pushLinkPayload(Object? value) {
  final uri = notificationWebUri(value);
  return uri == null ? null : '$pushLinkPrefix'+uri.toString();
}

Future<void> openPushWebLink(Object? value) async {
  final uri = notificationWebUri(value);
  if (uri == null) return;
  try {
    await launchUrl(uri, mode: LaunchMode.externalApplication);
  } catch (_) {
    // Browser launch failure must not break notification handling.
  }
}
