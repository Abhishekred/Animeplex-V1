import 'dart:async';
import 'package:supabase_flutter/supabase_flutter.dart';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:permission_handler/permission_handler.dart';
import '../../core/di/injector.dart';
import '../../core/models/film.dart';
import '../../core/models/episode.dart';
import '../../core/models/media_detail.dart';
import '../../core/models/media_item.dart';
import '../../core/models/provider_info.dart';
import '../../core/playback/resume_store.dart';
import '../../core/profiles/viewer_profile.dart';
import '../../core/repository/source_repository.dart';
import '../../core/ui/global_messenger.dart';
import '../../core/zmode/source_order_prefs.dart';
import '../../core/zmode/zmode_ids.dart';
import '../player/episode_player_route.dart';
import '../player/player_screen.dart';
import 'yuki_audio.dart';
import 'yuki_model_download.dart';
import 'yuki_overlay_permission_guide.dart';
import 'yuki_title.dart';

class YukiButton extends StatefulWidget {
  const YukiButton({super.key});
  @override
  State<YukiButton> createState() => _YukiButtonState();
}

class _YukiButtonState extends State<YukiButton> with WidgetsBindingObserver {
  static const channel = MethodChannel('animeplex/yuki');
  bool searching = false;
  ({String owner,String title,String kind,int? season,int? episode})? lastPlayback;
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
      if (call.method == 'movie') return _movie(call.arguments as String,kind:'movie');
      if (call.method == 'entertainment') {
        final args=Map<Object?,Object?>.from(call.arguments as Map);
        return _movie(args['title'] as String? ?? '',kind:args['kind'] as String? ?? 'any',season:args['season'] as int?,episode:args['episode'] as int?,next:args['next']==true);
      }
      if (call.method == 'catalog') {
        final args = Map<Object?, Object?>.from(call.arguments as Map);
        return _catalog(args['action'] as String? ?? '', args['title'] as String? ?? '',kind:args['kind'] as String? ?? 'any',genre:args['genre'] as String? ?? '');
      }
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

  String _safeTitle(String title) => title.replaceAll(RegExp(r'https?://\S+|www\.\S+',caseSensitive:false),'').replaceAll(RegExp(r'[\r\n]'),' ').trim();
  ZKind _kind(String kind) => kind=='anime'?ZKind.anime:kind=='series'||kind=='drama'?ZKind.tv:ZKind.movie;
  bool _video(ProviderType type) => type==ProviderType.anime || type==ProviderType.movie;
  bool _matchesKind(MediaDetail detail,String kind) {
    if(!_video(detail.type)) return false;
    if(kind=='anime') return detail.type==ProviderType.anime;
    if(kind=='movie') return detail.isFilm;
    if(kind=='series'||kind=='drama') return detail.type==ProviderType.movie&&!detail.isFilm;
    return true;
  }
  int? _season(Episode ep) => ep.season ?? int.tryParse(RegExp(r'(?:season\s*|\bS)(\d+)',caseSensitive:false).firstMatch(ep.title)?.group(1) ?? '');
  int? _episode(Episode ep) => ep.number?.toInt() ?? int.tryParse(RegExp(r'(?:episode\s*|\bE|\bEp\.?\s*)(\d+)',caseSensitive:false).firstMatch(ep.title)?.group(1) ?? '');
  Future<String> _catalog(String action,String query,{String kind='any',String genre=''}) async {
    final owner=profile;
    final repo=sl<SourceRepository>();
    final titles=<String>{};
    final prefs=sl.isRegistered<SourceOrderPrefs>() ? sl<SourceOrderPrefs>() : null;
    final sources=activeSources(applySourceOrder(repo.loadedSources,prefs?.get(_kind(kind)) ?? const []),excluded:prefs?.excluded(_kind(kind)) ?? const {});
    for(final source in sources.take(5)) {
      if(!mounted || owner!=profile || sl<ViewerProfileStore>().activeProfile.isKids) return '';
      try {
        final items=await (query.isNotEmpty ? repo.search(query,sourceId:source.id) : repo.popular(sourceId:source.id)).timeout(const Duration(seconds:8));
        for(final item in items) {
          if(!_video(item.type)||item.isAdult) continue;
          if(kind=='anime'&&item.type!=ProviderType.anime) continue;
          if((kind=='series'||kind=='drama')&&item.type!=ProviderType.movie) continue;
          if(action=='catalog' && !yukiTitleMatches(query,item.title,item.englishTitle)) continue;
          if(kind=='movie'||kind=='series'||kind=='drama'||genre.isNotEmpty) {
            final detail=await repo.detail(item.url,sourceId:source.id).timeout(const Duration(seconds:8));
            if(!_matchesKind(detail,kind)||detail.isAdult) continue;
            if(genre.isNotEmpty&&!detail.genres.any((g)=>g.toLowerCase().contains(genre.toLowerCase()))) continue;
          }
          final title=_safeTitle(item.title);
          if(title.isNotEmpty && title.length<=100) titles.add(title);
          if(titles.length>=5) break;
        }
      } catch (_) { continue; }
      if(titles.length>=5 || (action=='catalog' && titles.isNotEmpty)) break;
    }
    if(!mounted || owner!=profile || sl<ViewerProfileStore>().activeProfile.isKids) return '';
    if(titles.isEmpty) return 'मुझे AnimePlex में अभी इसका नतीजा नहीं मिला।';
    return action=='catalog' ? 'AnimePlex की खोज में यह मिला: ${titles.first}।' : 'AnimePlex में ये देख सकते हो: ${titles.join(', ')}।';
  }

  Future<String> _movie(String title,{String kind='any',int? season,int? episode,bool next=false}) async {
    if (searching) return 'मैं अभी ढूँढ रही हूँ, एक पल।';
    final recent=lastPlayback;
    if(next&&title.trim().isEmpty) {
      if(recent==null||recent.owner!=profile) return 'किस anime या series का अगला episode देखना है? 😊';
      title=recent.title;kind=recent.kind;season=recent.season;
      episode=(recent.episode??0)+1;
    } else if(next&&episode==null) {
      if(recent==null||recent.owner!=profile||!yukiTitleMatches(title,recent.title,null)) return 'कौन सा episode देखा था? उसका नंबर बताओ। 😊';
      season=season??recent.season;episode=(recent.episode??0)+1;
    }
    final query = title.trim().toLowerCase();
    if (query.isEmpty) return 'कौन सा title देखना है? 😊';
    searching = true;
    final owner = profile;
    try {
      final repo = sl<SourceRepository>();
      final prefs = sl.isRegistered<SourceOrderPrefs>() ? sl<SourceOrderPrefs>() : null;
      final sources = activeSources(
        applySourceOrder(repo.loadedSources, prefs?.get(_kind(kind)) ?? const []),
        excluded: prefs?.excluded(_kind(kind)) ?? const {},
      );
      for (final source in sources) {
        if (!mounted || owner != profile) break;
        try {
          final results = await repo.search(title, sourceId: source.id)
              .timeout(const Duration(seconds: 12));
          final exact=results.where((item)=>yukiTitleMatches(query,item.title,item.englishTitle)).toList();
          final near=results.where((item)=>yukiTitleNear(query,item.title,item.englishTitle)).toList();
          // Never select arbitrary or ambiguous results.
          final matches=exact.isNotEmpty ? exact : near.length==1 ? near : exact;
          for (final item in matches) {
            final film = await repo.detail(item.url, sourceId: source.id)
                .timeout(const Duration(seconds: 18));
            if (!_matchesKind(film,kind)||film.isAdult||film.episodes.isEmpty) continue;
            final ordered=film.episodes.toList()..sort((a,b){
              final seasonOrder=(_season(a)??1).compareTo(_season(b)??1);
              return seasonOrder!=0?seasonOrder:(_episode(a)??99999).compareTo(_episode(b)??99999);
            });
            final candidates=ordered.where((e)=>e.available&&(season==null||(_season(e)??(season==1?1:0))==season)).toList();
            if(candidates.isEmpty) continue;
            Episode? selected;
            if(episode!=null) {
              final exactEpisodes=candidates.where((e)=>_episode(e)==episode).toList();
              if(exactEpisodes.length==1) selected=exactEpisodes.single;
              else if(season!=null&&episode!>0&&episode!<=candidates.length&&candidates.every((e)=>_season(e)==season)) selected=candidates[episode!-1];
              if(selected==null) continue;
            } else {
              selected=candidates.first;
            }
            final firstEpisode=selected;
            final startIndex=ordered.indexOf(firstEpisode);
            final sources = await repo.sources(firstEpisode.url, sourceId: source.id, fast: true)
                .timeout(const Duration(seconds: 25));
            if (sources.isEmpty) continue;
            if (!mounted || owner != profile || sl<ViewerProfileStore>().activeProfile.isKids) return '';
            final nav = rootNavigatorKey.currentState;
            if (nav == null) return 'AnimePlex खोलिए।';
            unawaited(nav.push(EpisodePlayerRoute(builder: (_) => PlayerScreen(
              sourceId: source.id, resume: sl<ResumeStore>(),
              episodes: ordered, startIndex:startIndex, showTitle: film.title, showUrl: film.url,
              cover: film.cover, coverHeaders: film.coverHeaders, isMovie: film.isFilm,
              malId:film.malId, tmdbId:film.tmdbId, tmdbIsTv:film.tmdbIsTv, imdbId:film.imdbId,
              resolveSources: (url) async => url == firstEpisode.url ? sources : await repo.sources(url, sourceId: source.id),
              pollSources: (url) => repo.polledSources(url, sourceId: source.id),
            ))));
            lastPlayback=(owner:owner,title:film.title,kind:film.type==ProviderType.anime?'anime':film.isFilm?'movie':kind=='drama'?'drama':'series',season:_season(firstEpisode),episode:episode??_episode(firstEpisode)??1);
            return '';
          }
        } catch (_) { continue; }
      }
      return 'मुझे यह title या माँगा हुआ episode उपलब्ध sources में नहीं मिला। 🥺';
    } finally { searching = false; }
  }

  Future<void> _settings() async {
    if (sl<ViewerProfileStore>().activeProfile.isKids) return;
    final scope = profile;
    final name = await channel.invokeMethod<String>('name', scope) ?? 'Yuki';
    if (!mounted) return;
    var edited = name;
    final action = await showDialog<String>(context: context, builder: (ctx) =>
      AlertDialog(title: const Text('AnimePlex की यूकी'), content: Column(
        mainAxisSize: MainAxisSize.min, children: [
          TextFormField(initialValue: name, maxLength: 30, decoration: const InputDecoration(labelText: 'साथी का नाम'),
            onChanged: (v) => edited = v.trim()),
          TextButton(onPressed: () => Navigator.pop(ctx, 'model'), child: const Text('Select Yuki (VRM / GLB)')),
          TextButton.icon(onPressed: () => Navigator.pop(ctx, 'download'),
            icon: const Icon(Icons.download_rounded), label: const Text('Download Yuki')),
          const Text('यूकी स्क्रीन पर दिखेगी। टैप करके बातचीत शुरू करें। आवाज़ पहचान के लिए फ़ोन का speech service इस्तेमाल होता है। उपलब्ध होने पर ऑफ़लाइन पहचान, अन्यथा फ़ोन की ऑनलाइन voice typing सेवा इस्तेमाल हो सकती है। केवल पहचाना गया टेक्स्ट यूकी के AI को जाता है।'),
        ]), actions: [
          TextButton(onPressed: () => Navigator.pop(ctx, 'disable'), child: const Text('बंद करें')),
          FilledButton(onPressed: () => Navigator.pop(ctx, 'enable'), child: const Text('चालू करें')),
        ]));
    if (!mounted || action == null || scope != profile) return;
    if (action == 'download') {
      await showDialog<void>(context: context, barrierDismissible: false,
        builder: (_) => YukiModelDownloadDialog(profile: scope,
          isCurrent: () => mounted && profile == scope && !sl<ViewerProfileStore>().activeProfile.isKids));
      return;
    }
    try {
      if (action == 'enable') {
        // Ask only when the corresponding Android permission is missing.
        if (!await Permission.microphone.isGranted &&
            !(await Permission.microphone.request()).isGranted) {
          if (mounted) showGlobalSnack('यूकी की voice service के लिए माइक्रोफ़ोन की अनुमति चाहिए।');
          return;
        }
        if (!mounted || scope != profile || sl<ViewerProfileStore>().activeProfile.isKids) return;
        final granted = await channel.invokeMethod<bool>('overlayGranted') == true;
        if (!mounted || scope != profile) return;
        if (!granted) {
          final allowed = await showDialog<bool>(
            context: context,
            barrierDismissible: false,
            builder: (_) => YukiOverlayPermissionGuide(
              checkPermission: () async => await channel.invokeMethod<bool>('overlayGranted') == true,
              openSettings: () => channel.invokeMethod<void>('openOverlaySettings'),
              isCurrent: () => mounted && scope == profile && !sl<ViewerProfileStore>().activeProfile.isKids,
            ),
          );
          if (allowed != true) return;
        }
        if (!mounted || scope != profile || sl<ViewerProfileStore>().activeProfile.isKids) return;
        // A readable selected model is enough, including a manually chosen VRM.
        // Never enable a placeholder avatar when automatic installation fails.
        final hasModel = await channel.invokeMethod<bool>('selectedModelAvailable', {'profile': scope}) == true;
        if (!mounted || scope != profile || sl<ViewerProfileStore>().activeProfile.isKids) return;
        if (!hasModel) {
          final installed = await showDialog<bool>(context: context, barrierDismissible: false,
            builder: (_) => YukiModelDownloadDialog(profile: scope, autoFinish: true,
              isCurrent: () => mounted && scope == profile && !sl<ViewerProfileStore>().activeProfile.isKids));
          if (installed != true) return;
        }
      }
      if (!mounted || scope != profile || sl<ViewerProfileStore>().activeProfile.isKids) return;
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
