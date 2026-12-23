import 'package:dio/dio.dart';
import 'package:package_info_plus/package_info_plus.dart';

import '../app_config.dart';
import '../environment.dart';
import 'announcement.dart';

/// Fetches active announcements published from the AnimePlex admin panel.
/// and records any not-yet-seen announcements that target the running version.
///
/// Read-only and fail-safe: offline, Supabase down, or malformed JSON all resolve
/// to "nothing new" — it never throws and never blocks launch.
class AnnouncementService {
  AnnouncementService(this._dio, this._store);

  final Dio _dio;
  final AnnouncementStore _store;

  /// Fetch + store new announcements. Returns the freshly-arrived ones (newest
  /// first) so the caller can pop the launch sheet; the history list reads from
  /// the store. Returns `[]` on any error.
  Future<List<Announcement>> check() async {
    try {
      final res = await _dio.get<List<dynamic>>(
        kAnnouncementsUrl,
        queryParameters: const {
          'select': 'id,title,body,type,action_url,action_label,image_url,min_version,max_version,created_at',
          'is_active': 'eq.true',
          'order': 'created_at.desc',
          'limit': '1000',
        },
        options: Options(
          headers: const {
            'apikey': Environment.supabaseAnonKey,
            'Accept': 'application/json',
          },
          receiveTimeout: const Duration(seconds: 12),
          sendTimeout: const Duration(seconds: 12),
        ),
      );
      final list = res.data ?? const [];
      if (list.isEmpty) return const [];

      final current = _normalize((await PackageInfo.fromPlatform()).version);
      final fresh = <Announcement>[];
      var stamp = DateTime.now().millisecondsSinceEpoch;
      for (final row in list) {
        if (row is! Map) continue;
        final raw = announcementFeedEntry(row);
        final a = Announcement.fromJson(raw);
        if (a == null) continue;
        if (_store.has(a.id)) continue; // already recorded on a prior run
        await _store.saveNew(a, stamp);
        stamp += 1; // keep insertion order stable for the history list
        if (_targetsVersion(raw, current)) {
          fresh.add(a);
        } else {
          // Out of the target version window → keep it in history but don't pop
          // it (and never pop it later, even after an app update).
          await _store.markSeen(a.id);
        }
      }
      return fresh;
    } catch (_) {
      return const [];
    }
  }

  /// A version-targeted announcement shows only when the running version is
  /// within [minVersion, maxVersion] (either bound optional).
  bool _targetsVersion(Map raw, String current) {
    final min = _normalize((raw['minVersion'] ?? '').toString());
    final max = _normalize((raw['maxVersion'] ?? '').toString());
    if (min.isNotEmpty && _cmp(current, min) < 0) return false;
    if (max.isNotEmpty && _cmp(current, max) > 0) return false;
    return true;
  }

  /// "v1.6.0+12" → "1.6.0" (digits and dots only).
  static String _normalize(String raw) {
    final m = RegExp(r'(\d+(?:\.\d+)*)').firstMatch(raw.trim());
    return m?.group(1) ?? '';
  }

  /// -1 / 0 / 1 comparison of dotted-int versions.
  static int _cmp(String a, String b) {
    final pa = a.split('.').map((e) => int.tryParse(e) ?? 0).toList();
    final pb = b.split('.').map((e) => int.tryParse(e) ?? 0).toList();
    final len = pa.length > pb.length ? pa.length : pb.length;
    for (var i = 0; i < len; i++) {
      final x = i < pa.length ? pa[i] : 0;
      final y = i < pb.length ? pb[i] : 0;
      if (x != y) return x > y ? 1 : -1;
    }
    return 0;
  }
}

/// Adapt database columns to the app's existing announcement and version format.
/// A missing label gets the existing admin convention, "Open".
Map<String, dynamic> announcementFeedEntry(Map row) {
  final link = (row['action_url'] ?? '').toString().trim();
  final label = (row['action_label'] ?? '').toString().trim();
  final date = (row['created_at'] ?? '').toString();
  final image = (row['image_url'] ?? '').toString().trim();
  return {
    'id': row['id'],
    'title': row['title'],
    'body': row['body'],
    'type': row['type'],
    'date': date.length >= 10 ? date.substring(0, 10) : null,
    'action': link.isEmpty ? null : {'label': label.isEmpty ? 'Open' : label, 'url': link},
    'imageUrl': image.startsWith('https://') ? image : null,
    'minVersion': row['min_version'],
    'maxVersion': row['max_version'],
  };
}
