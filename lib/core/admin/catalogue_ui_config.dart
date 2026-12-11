import 'package:flutter/foundation.dart';

/// Versioned, allowlisted presentation flags. No executable remote code.
class CatalogueUiConfig {
  const CatalogueUiConfig({
    this.enabled = false,
    this.seriesSeeAll = false,
    this.seriesCount = false,
    this.glassBottom = false,
    this.movieColumns = 3,
    this.showTrending = true,
  });

  static const defaults = CatalogueUiConfig();
  static final current = ValueNotifier<CatalogueUiConfig>(defaults);

  final bool enabled, seriesSeeAll, seriesCount, glassBottom, showTrending;
  final int movieColumns;

  static CatalogueUiConfig? parse(Object? raw) {
    if (raw is! Map || raw['version'] != 1) return null;
    for (final key in ['enabled','series_see_all','series_count','glass_bottom','show_trending']) {
      if (raw[key] is! bool) return null;
    }
    final columns = raw['movie_columns'];
    if (columns is! int || columns < 2 || columns > 4) return null;
    if (raw['enabled'] == false) return defaults;
    return CatalogueUiConfig(
      enabled: true,
      seriesSeeAll: raw['series_see_all'] == true,
      seriesCount: raw['series_count'] == true,
      glassBottom: raw['glass_bottom'] == true,
      movieColumns: columns,
      showTrending: raw['show_trending'] == true,
    );
  }

  static void apply(Object? raw) {
    final parsed = parse(raw);
    if (parsed == null) return;
    final old = current.value;
    if (old.enabled == parsed.enabled &&
        old.seriesSeeAll == parsed.seriesSeeAll &&
        old.seriesCount == parsed.seriesCount &&
        old.glassBottom == parsed.glassBottom &&
        old.movieColumns == parsed.movieColumns &&
        old.showTrending == parsed.showTrending) return;
    current.value = parsed;
  }
}
