import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/features/assistant/yuki_title.dart';

void main() {
  test('voice search tolerates punctuation, spacing and release year', () {
    expect(yukiTitleMatches('Spider Man', 'Spider-Man (2002)', null), isTrue);
    expect(yukiTitleMatches("howls moving castle", "Howl’s Moving Castle", null), isTrue);
    expect(yukiTitleMatches('दंगल', 'Dangal', 'दंगल'), isTrue);
  });

  test('conservative spelling correction', () {
    expect(yukiTitleNear('Dhurandar','Dhurandhar',null),isTrue);
    expect(yukiTitleNear('Dhurandhar','Dhurandhar 2',null),isFalse);
    expect(yukiTitleNear('Dune','Dunes',null),isFalse);
  });

  test('never opens a sequel or arbitrary first result for a short title', () {
    expect(yukiTitleMatches('Dune', 'Dune: Part Two', null), isFalse);
    expect(yukiTitleMatches('', 'Dune', ''), isFalse);
  });
}
