import 'dart:async';
import 'package:supabase_flutter/supabase_flutter.dart';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:permission_handler/permission_handler.dart';
import '../../core/di/injector.dart';
import '../../core/models/film.dart';
import '../../core/playback/resume_store.dart';
import '../../core/profiles/viewer_profile.dart';
import '../../core/repository/source_repository.dart';
import '../../core/ui/global_messenger.dart';
import '../../core/zmode/source_order_prefs.dart';
import '../../core/zmode/zmode_ids.dart';
import '../player/episode_player_route.dart';
import '../player/player_screen.dart';
import 'yuki_audio.dart';
import 'yuki_title.dart';

class YukiButton extends StatefulWidget {
  const YukiButton({super.key});
  @override
  State<YukiButton> createState() => _YukiButtonState();
}

class _YukiButtonState extends State<YukiButton> with WidgetsBindingObserver {
  static const channel = MethodChannel('animeplex/yuki');
  bool searching = false;
  StreamSubscription<AuthState>? authChanges;
  String get profile {
    final store = sl<ViewerProfileStore>();
    return '${store.ownerKey}/${store.dataProfileId}';
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    authChanges = Supabase.instance.client.auth.onAuthStateChange.listen((state) {
      channel.invokeMethod<void>('session', state.session?.accessToken);
    });
    channel.setMethodCallHandler((call) async {
      if (!mounted || sl<ViewerProfileStore>().activeProfile.isKids) return null;
      if (call.method == 'movie') return _movie(call.arguments as String);
      if (call.method == 'hindi') {
        return await YukiAudio.select?.call(call.arguments == true) ?? 'wait';
      }
      return null;
    });
    WidgetsBinding.instance.addPostFrameCallback((_) { if (mounted) _resume(); });
  }

  Future<void> _resume() async {
    try {
      await channel.invokeMethod<void>('session', Supabase.instance.client.auth.currentSession?.accessToken);
      if (mounted) await channel.invokeMethod<void>('resume', profile);
    }
    on PlatformException catch (e) { if (mounted) showGlobalSnack(e.message ?? 'यूकी अभी उपलब्ध नहीं है।'); }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) _resume();
  }

  Future<String> _movie(String title) async {
    if (searching) return 'मैं अभी ढूँढ रही हूँ, एक पल।';
    final query = title.trim().toLowerCase();
    if (query.isEmpty) return 'फ़िल्म का नाम बताइए।';
    searching = true;
    final owner = profile;
    try {
      final repo = sl<SourceRepository>();
      final prefs = sl.isRegistered<SourceOrderPrefs>() ? sl<SourceOrderPrefs>() : null;
      final sources = activeSources(
        applySourceOrder(repo.loadedSources, prefs?.get(ZKind.movie) ?? const []),
        excluded: prefs?.excluded(ZKind.movie) ?? const {},
      );
      for (final source in sources) {
        if (!mounted || owner != profile) break;
        try {
          final results = await repo.search(title, sourceId: source.id)
              .timeout(const Duration(seconds: 12));
          for (final item in results.where((item) =>
              yukiTitleMatches(query, item.title, item.englishTitle))) {
            final film = await repo.detail(item.url, sourceId: source.id)
                .timeout(const Duration(seconds: 18));
            if (!film.isFilm || film.episodes.isEmpty) continue;
            final firstEpisode = film.episodes.first;
            final sources = await repo.sources(firstEpisode.url, sourceId: source.id, fast: true)
                .timeout(const Duration(seconds: 25));
            if (sources.isEmpty) continue;
            if (!mounted || owner != profile || sl<ViewerProfileStore>().activeProfile.isKids) return '';
            final nav = rootNavigatorKey.currentState;
            if (nav == null) return 'AnimePlex खोलिए।';
            unawaited(nav.push(EpisodePlayerRoute(builder: (_) => PlayerScreen(
              sourceId: source.id, resume: sl<ResumeStore>(),
              episodes: film.episodes, showTitle: film.title, showUrl: film.url,
              cover: film.cover, coverHeaders: film.coverHeaders, isMovie: true,
              resolveSources: (url) async => url == firstEpisode.url ? sources : await repo.sources(url, sourceId: source.id),
              pollSources: (url) => repo.polledSources(url, sourceId: source.id),
            ))));
            return '';
          }
        } catch (_) { continue; }
      }
      return 'मुझे यह फ़िल्म उपलब्ध स्रोतों में नहीं मिली।';
    } finally { searching = false; }
  }

  Future<void> _settings() async {
    final scope = profile;
    final name = await channel.invokeMethod<String>('name', scope) ?? 'Yuki';
    if (!mounted) return;
    var edited = name;
    final action = await showDialog<String>(context: context, builder: (ctx) =>
      AlertDialog(title: const Text('AnimePlex की यूकी'), content: Column(
        mainAxisSize: MainAxisSize.min, children: [
          TextFormField(initialValue: name, maxLength: 30, decoration: const InputDecoration(labelText: 'साथी का नाम'),
            onChanged: (v) => edited = v.trim()),
          TextButton(onPressed: () => Navigator.pop(ctx, 'model'), child: const Text('VRM अवतार चुनें')),
          const Text('यूकी स्क्रीन पर दिखेगी। टैप करके बातचीत शुरू करें। आवाज़ समझने के लिए बातचीत का ऑडियो इंटरनेट से भेजा जाता है; अलग भाषा पैक की ज़रूरत नहीं है।'),
        ]), actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, 'disable'), child: const Text('बंद करें')),
          FilledButton(onPressed: () => Navigator.pop(ctx, 'enable'), child: const Text('चालू करें')),
        ]));
    if (!mounted || action == null || scope != profile) return;
    try {
      if (action == 'enable' && !(await Permission.microphone.request()).isGranted) {
        showGlobalSnack('बात करने के लिए माइक्रोफ़ोन की अनुमति चाहिए।');
        return;
      }
      if (!mounted || scope != profile) return;
      final message = await channel.invokeMethod<String>(action, {
        'name': edited.isEmpty ? 'Yuki' : edited, 'profile': scope,
      });
      if (message != null && mounted) showGlobalSnack(message);
    } on PlatformException catch (e) { showGlobalSnack(e.message ?? 'यूकी अभी उपलब्ध नहीं है।'); }
  }

  @override
  void dispose() {
    authChanges?.cancel();
    channel.invokeMethod<void>('session', null);
    channel.setMethodCallHandler(null);
    WidgetsBinding.instance.removeObserver(this);
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => FloatingActionButton.small(
    heroTag: null, tooltip: 'AnimePlex assistant', onPressed: _settings,
    child: const Icon(Icons.record_voice_over),
  );
}
