import 'package:flutter/services.dart';
import 'package:supabase_flutter/supabase_flutter.dart';

import '../../core/di/injector.dart';
import '../../core/profiles/viewer_profile.dart';
import '../auth/auth_cubit.dart';

/// Independent of YukiButton's mount/dispose lifecycle. Only returns the
/// current live session for the active non-kids profile; never stores a token.
class YukiPrivateDownloadAuth {
  static const channel = MethodChannel('animeplex/yuki-private-download');

  static void install() {
    channel.setMethodCallHandler((call) async {
      if (call.method != 'sessionForVoice') {
        throw MissingPluginException();
      }
      final scope = call.arguments;
      if (scope is! String || !sl.isRegistered<ViewerProfileStore>()) {
        return null;
      }
      final store = sl<ViewerProfileStore>();
      bool currentScope() =>
          store.isLoadedForCurrentUser &&
          !store.activeProfile.isKids &&
          scope == '${store.ownerKey}/${store.dataProfileId}';
      try {
        final auth = Supabase.instance.client.auth;
        return await resolveYukiPrivateVoiceSession(
          scope: scope,
          currentScope: currentScope,
          readSession: () {
            final s = auth.currentSession;
            if (s == null) return null;
            return (
              userId: s.user.id,
              token: s.accessToken,
              expired: s.isExpired,
            );
          },
          refreshSession: () async {
            if (sl.isRegistered<AuthCubit>()) {
              await sl<AuthCubit>().ensureFreshSession();
            }
          },
        );
      } catch (_) {
        return null;
      }
    });
  }
}

typedef VoiceSession = ({String userId, String token, bool expired});

/// Revalidate scope after an asynchronous refresh to avoid handing a token
/// from a different account or profile to a stale native settings screen.
Future<String?> resolveYukiPrivateVoiceSession({
  required String scope,
  required bool Function() currentScope,
  required VoiceSession? Function() readSession,
  required Future<void> Function() refreshSession,
}) async {
  final owner = scope.split('/').first;
  if (owner.isEmpty || owner == 'local' || !currentScope()) return null;
  var session = readSession();
  if (session == null || session.userId != owner) return null;
  if (session.expired) {
    await refreshSession();
    if (!currentScope()) return null;
    session = readSession();
  }
  if (session == null ||
      session.expired ||
      session.userId != owner ||
      session.token.isEmpty ||
      !currentScope()) {
    return null;
  }
  return session.token;
}
