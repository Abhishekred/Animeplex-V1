part of 'player_screen.dart';

// Glass dock sizing for the Flutter fallback; Android's native player retains
// its own native glass implementation and the Classic controls stay unchanged.
class _GlassDockLayout {
  const _GlassDockLayout({required this.enabled, required this.portrait, required this.width});
  final bool enabled;
  final bool portrait;
  final double width;
  bool get compact => portrait || width < 600;
  double get side => compact ? 12 : 20;
  double get playSize => enabled ? (width < 300 ? 58 : 70) : 58;
  double get stepSize => enabled ? (width < 300 ? 46 : 60) : 46;
  double get spacing => enabled ? (width < 300 ? 12 : compact ? 28 : 68) : 24;
}

class _GlassDockTitle extends StatelessWidget {
  const _GlassDockTitle({required this.text, required this.logo, required this.glass, required this.compact});
  final String text;
  final String? logo;
  final bool glass;
  final bool compact;

  @override
  Widget build(BuildContext context) {
    final fallback = Text(
      text,
      style: AppText.headline.copyWith(
        color: glass ? const Color(0xEBFFFFFF) : Colors.white,
        fontSize: glass ? 14.5 : null,
        fontWeight: glass ? FontWeight.w400 : null,
      ),
      maxLines: 1,
      overflow: TextOverflow.ellipsis,
    );
    final url = logo;
    if (!glass || url == null || !(url.startsWith('https://') || url.startsWith('http://'))) return fallback;
    return CachedNetworkImage(
      imageUrl: url,
      width: 200,
      height: compact ? 34 : 46,
      fit: BoxFit.contain,
      alignment: Alignment.centerLeft,
      placeholder: (_, _) => fallback,
      errorWidget: (_, _, _) => fallback,
    );
  }
}
