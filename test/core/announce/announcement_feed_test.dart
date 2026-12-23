import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/core/announce/announcement.dart';
import 'package:watch_app/core/announce/announcement_service.dart';

void main() {
  test('database announcement preserves content and version bounds', () {
    final raw = announcementFeedEntry({
      'id': 'id', 'title': 'News', 'body': 'Read this', 'type': 'warning',
      'action_url': 'https://animeplex.example/notice',
      'image_url': 'https://animeplex.example/image.png',
      'created_at': '2026-12-23T10:00:00Z',
      'min_version': '1.0.0', 'max_version': '2.0.0',
    });
    final announcement = Announcement.fromJson(raw)!;
    expect(announcement.title, 'News');
    expect(announcement.actionLabel, 'Open');
    expect(announcement.actionUrl, 'https://animeplex.example/notice');
    expect(announcement.date, '2026-12-23');
    expect(raw['minVersion'], '1.0.0');
    expect(raw['maxVersion'], '2.0.0');
  });
  test('unsupported image and action links are ignored', () {
    final raw = announcementFeedEntry({'id':'id','title':'Notice','action_url':'javascript:bad','image_url':'http://example.com/img.png'});
    final announcement = Announcement.fromJson(raw)!;
    expect(announcement.actionUrl, isNull);
    expect(announcement.imageUrl, isNull);
  });
}
