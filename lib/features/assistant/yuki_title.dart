/// Recognizers omit punctuation and catalogue entries often append a release year.
String yukiTitleKey(String title) => title.toLowerCase()
    .replaceAll(RegExp(r'\s*\((?:19|20)\d{2}\)\s*$'), '')
    .replaceAll(RegExp(r"['’]"), '')
    .replaceAll(RegExp(r'[:.,!?()\-]+'), ' ')
    .replaceAll(RegExp(r'\s+'), ' ').trim();

bool yukiTitleMatches(String spoken, String title, String? alternate) {
  final query = yukiTitleKey(spoken);
  return query.isNotEmpty && (yukiTitleKey(title) == query ||
      (alternate != null && yukiTitleKey(alternate) == query));
}
