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

/// Conservative edit-distance fallback: no fuzzy match for very short titles
/// or different word counts (which could accidentally select a sequel).
bool yukiTitleNear(String spoken,String title,String? alternate) {
  final a=yukiTitleKey(spoken);
  bool near(String other) {
    final b=yukiTitleKey(other);
    if(a.length<6 || b.length<6 || a.split(' ').length!=b.split(' ').length) return false;
    if((a.length-b.length).abs()>1 || a[0]!=b[0]) return false;
    var row=List<int>.generate(b.length+1,(i)=>i);
    for(var i=1;i<=a.length;i++){
      final next=<int>[i];
      for(var j=1;j<=b.length;j++){
        final choices=[row[j]+1,next[j-1]+1,row[j-1]+(a[i-1]==b[j-1]?0:1)]..sort();
        next.add(choices.first);
      }
      row=next;
    }
    return row.last<=1;
  }
  return near(title)||(alternate!=null && near(alternate));
}
