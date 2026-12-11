import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/core/notify/push_web_link.dart';

void main() {
  test('HTTPS notification links use a distinct payload', () {
    const url = 'https://example.com/watch?a=1';
    expect(notificationWebUri(url)?.toString(), url);
    expect(pushLinkPayload(url), '$pushLinkPrefix$url');
  });
  test('unsafe or malformed links never become notification actions', () {
    for (final url in [null, '', 'http://example.com', 'javascript:alert(1)',
      'file:///data/local', 'intent://example', 'https://', 'https://user:pass@example.com',
      'https://example.com/a b', 'https://example.com/\nnext']) {
      expect(notificationWebUri(url), isNull, reason: '$url');
      expect(pushLinkPayload(url), isNull);
    }
  });
}
