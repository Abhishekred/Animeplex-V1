import 'package:flutter_test/flutter_test.dart';
import 'package:watch_app/core/admin/catalogue_ui_config.dart';

void main() {
  final flags = <String, dynamic>{
    'version': 1, 'enabled': true, 'series_see_all': true,
    'series_count': true, 'glass_bottom': true, 'movie_columns': 4,
    'show_trending': false,
  };
  test('disabled remote controls preserve original UI', () {
    final config = CatalogueUiConfig.parse({...flags, 'enabled': false})!;
    expect(config.seriesSeeAll, false);
    expect(config.seriesCount, false);
    expect(config.glassBottom, false);
    expect(config.movieColumns, 3);
    expect(config.showTrending, true);
  });
  test('valid flags opt into supported controls', () {
    final config = CatalogueUiConfig.parse(flags)!;
    expect(config.seriesSeeAll, true);
    expect(config.seriesCount, true);
    expect(config.glassBottom, true);
    expect(config.movieColumns, 4);
    expect(config.showTrending, false);
  });
  test('malformed flags and unknown versions are rejected', () {
    expect(CatalogueUiConfig.parse({...flags, 'version': 2}), isNull);
    expect(CatalogueUiConfig.parse({...flags, 'movie_columns': 99}), isNull);
    expect(CatalogueUiConfig.parse({...flags, 'series_count': 'true'}), isNull);
  });
}
