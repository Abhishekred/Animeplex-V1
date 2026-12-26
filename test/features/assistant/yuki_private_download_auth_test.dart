import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/features/assistant/yuki_private_download_auth.dart';

void main() {
  const live = (userId: 'owner', token: 'one-time-live-token', expired: false);
  const expired = (userId: 'owner', token: 'old-token', expired: true);
  test('uses a current live session without an extra login prompt', () async {
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default',
      currentScope: () => true,
      readSession: () => live,
      refreshSession: () async => fail('Do not refresh a live session'),
    ), live.token);
  });
  test('declines guests, mismatched profiles, other accounts and no session', () async {
    for (final scope in ['local/default', 'other/default']) {
      expect(await resolveYukiPrivateVoiceSession(
        scope: scope, currentScope: () => true,
        readSession: () => live, refreshSession: () async {},
      ), isNull);
    }
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default', currentScope: () => false,
      readSession: () => live, refreshSession: () async {},
    ), isNull);
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default', currentScope: () => true,
      readSession: () => null, refreshSession: () async {},
    ), isNull);
  });
  test('refreshes expired session and rechecks user and profile after awaiting', () async {
    VoiceSession? session = expired;
    var current = true;
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default', currentScope: () => current,
      readSession: () => session,
      refreshSession: () async { session = live; },
    ), live.token);
    session = expired;
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default', currentScope: () => current,
      readSession: () => session,
      refreshSession: () async { session = live; current = false; },
    ), isNull);
    current = true;
    session = expired;
    expect(await resolveYukiPrivateVoiceSession(
      scope: 'owner/default', currentScope: () => current,
      readSession: () => session,
      refreshSession: () async { session = (userId: 'other', token: 'other', expired: false); },
    ), isNull);
  });
}
