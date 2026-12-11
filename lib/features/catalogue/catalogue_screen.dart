import 'dart:async';

import 'package:flutter/material.dart';
import 'package:liquid_glass_widgets/liquid_glass_widgets.dart';

import '../../core/ui/liquid_nav_glass.dart';
import '../../core/ui/nav_prefs.dart';

import '../../core/di/injector.dart';
import '../../core/admin/catalogue_ui_config.dart';
import '../../core/admin/admin_controls_sync.dart';
import '../../core/repository/curated_catalogue.dart';
import '../detail/detail_screen.dart';
import 'catalogue_art.dart';

class CatalogueScreen extends StatefulWidget {
  const CatalogueScreen({
    super.key,
    this.onSwitchCatalogue,
    this.continueWatching,
  });

  final VoidCallback? onSwitchCatalogue;
  final Widget? continueWatching;
  @override
  State<CatalogueScreen> createState() => _CatalogueScreenState();
}

class _CatalogueScreenState extends State<CatalogueScreen> {
  final repo = sl<CuratedCatalogue>();
  final scroll = ScrollController();
  final search = TextEditingController();
  final focus = FocusNode();
  Timer? debounce;
  Timer? _uiPoll;
  CatalogueUiConfig get ui => CatalogueUiConfig.current.value;
  void _uiChanged() { if (mounted) setState(() {}); }
  List<CuratedTitle> series = [], trending = [], movies = [], matches = [];
  List<String> platforms = [];
  String? platform;
  String query = '';
  bool loading = true,
      failed = false,
      more = false,
      paging = false,
      pageError = false;
  bool searching = false, finding = false, searchError = false;
  int generation = 0, searchGeneration = 0, offset = 0;
  static const pageSize = 12;

  @override
  void initState() {
    super.initState();
    scroll.addListener(nearEnd);
    CatalogueUiConfig.current.addListener(_uiChanged);
    _uiPoll = Timer.periodic(const Duration(minutes: 1), (_) {
      if (mounted && ModalRoute.of(context)?.isCurrent == true) {
        unawaited(AdminControlsSync.refresh());
      }
    });
    reload();
  }

  @override
  void dispose() {
    debounce?.cancel();
    _uiPoll?.cancel();
    CatalogueUiConfig.current.removeListener(_uiChanged);
    focus.dispose();
    search.dispose();
    scroll.dispose();
    super.dispose();
  }

  Future<void> reload() async {
    unawaited(AdminControlsSync.refresh(force: true));
    final version = ++generation;
    setState(() {
      loading = true;
      failed = false;
      more = false;
      paging = false;
      pageError = false;
    });
    try {
      final (labels, shows, banners, films) = await (
        repo.platforms(),
        repo.rail(kind: 'series', platform: platform, search: query),
        repo.rail(trending: true, platform: platform, search: query),
        repo.page(
          kind: 'movie',
          platform: platform,
          search: query,
          limit: pageSize + 1,
        ),
      ).wait;
      if (!mounted || generation != version) return;
      if (platform != null && !labels.contains(platform)) {
        platform = null;
        await reload();
        return;
      }
      setState(() {
        platforms = labels;
        series = shows;
        trending = banners;
        movies = films.take(pageSize).toList();
        offset = movies.length;
        more = films.length > pageSize;
        loading = false;
      });
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) nearEnd();
      });
    } catch (_) {
      if (mounted && version == generation)
        setState(() {
          failed = true;
          loading = false;
        });
    }
  }

  void nearEnd() {
    if (scroll.hasClients && scroll.position.extentAfter < 200 && !pageError)
      nextPage();
  }

  Future<void> nextPage() async {
    if (loading || paging || !more) return;
    final version = generation;
    setState(() {
      paging = true;
      pageError = false;
    });
    try {
      final batch = await repo.page(
        kind: 'movie',
        platform: platform,
        search: query,
        offset: offset,
        limit: pageSize + 1,
      );
      if (!mounted || version != generation) return;
      final items = batch.take(pageSize).toList();
      final ids = movies.map((t) => t.tmdbId).toSet();
      setState(() {
        offset += items.length;
        movies.addAll(items.where((t) => ids.add(t.tmdbId)));
        more = batch.length > pageSize;
        paging = false;
      });
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (mounted) nearEnd();
      });
    } catch (_) {
      if (mounted && version == generation)
        setState(() {
          pageError = true;
          paging = false;
        });
    }
  }

  void find(String value) {
    final version = ++searchGeneration;
    final term = value.trim();
    debounce?.cancel();
    setState(() {
      matches = [];
      finding = term.isNotEmpty;
      searchError = false;
    });
    if (term.isEmpty) return;
    debounce = Timer(const Duration(milliseconds: 220), () async {
      try {
        final result = await repo.page(
          search: term,
          platform: platform,
          limit: 30,
        );
        if (mounted && version == searchGeneration)
          setState(() {
            matches = result;
            finding = false;
          });
      } catch (_) {
        if (mounted && version == searchGeneration)
          setState(() {
            searchError = true;
            finding = false;
          });
      }
    });
  }

  void hideSearch() {
    debounce?.cancel();
    searchGeneration++;
    focus.unfocus();
    setState(() {
      searching = false;
      matches = [];
      finding = false;
      searchError = false;
    });
  }

  void apply({String? label, required String term}) {
    hideSearch();
    platform = label;
    query = term;
    if (scroll.hasClients) scroll.jumpTo(0);
    reload();
  }

  void open(CuratedTitle title) {
    if (searching) hideSearch();
    Navigator.of(context).push(DetailScreen.route(title.item));
  }

  void seeAllSeries() {
    final items = List<CuratedTitle>.of(series);
    Navigator.of(context).push(MaterialPageRoute<void>(
      builder: (_) => CatalogueSeeAllSeriesPage(items: items),
    ));
  }

  Widget _seeAllButton() {
    if (!ui.glassBottom) {
      return TextButton(onPressed: seeAllSeries,
        child: const Text('See All', style: TextStyle(color: Colors.white)));
    }
    return Padding(
      padding: const EdgeInsets.only(left: 8),
      child: _CatalogueGlassAction(
        label: 'See All',
        icon: Icons.chevron_right_rounded,
        onTap: seeAllSeries,
        highlighted: true,
        width: 104,
        height: 40,
      ),
    );
  }

  Widget heading(String name) => SliverToBoxAdapter(
    child: Padding(
      padding: const EdgeInsets.fromLTRB(10, 12, 10, 5),
      child: name == 'Trending'
          ? const CatalogueFireHeading()
          : Row(children: [
              Expanded(child: Text(name == 'Web Series' && ui.seriesCount ? '$name (${series.length})' : name,
                style: const TextStyle(color: Colors.white, fontWeight: FontWeight.w700, fontSize: 24, letterSpacing: .5))),
              if (name == 'Web Series' && ui.seriesSeeAll)
                _seeAllButton(),
            ]),
    ),
  );

  Widget rail(List<CuratedTitle> items, {required bool hero}) =>
      SliverToBoxAdapter(
        child: CatalogueRail(
          key: ValueKey((platform, query, hero)),
          items: items,
          hero: hero,
          onTap: open,
        ),
      );

  Widget status(String text, [VoidCallback? retry]) => SliverToBoxAdapter(
    child: Padding(
      padding: const EdgeInsets.all(18),
      child: Center(
        child: retry == null
            ? Text(text, style: const TextStyle(color: Colors.white70))
            : TextButton(onPressed: retry, child: Text(text)),
      ),
    ),
  );

  @override
  Widget build(BuildContext context) {
    final resultsVisible = searching && search.text.trim().isNotEmpty;
    return Scaffold(
      backgroundColor: Colors.black,
      appBar: AppBar(
        backgroundColor: const Color(0xffe50914),
        foregroundColor: Colors.white,
        automaticallyImplyLeading: false,
        titleSpacing: 12,
        toolbarHeight: 49,
        title: const Text(
          'Anime Plex',
          style: TextStyle(fontSize: 20, fontWeight: FontWeight.bold),
        ),
        actions: [
          if (widget.onSwitchCatalogue != null)
            IconButton(
              tooltip: 'Switch catalogue',
              icon: const Icon(Icons.swap_horiz),
              onPressed: widget.onSwitchCatalogue,
            ),
          IconButton(
            tooltip: searching ? 'Close search' : 'Search catalogue',
            icon: Icon(searching ? Icons.close : Icons.search),
            onPressed: () {
              if (searching) {
                hideSearch();
                return;
              }
              search.text = query;
              setState(() => searching = true);
              if (query.isNotEmpty) find(query);
              WidgetsBinding.instance.addPostFrameCallback((_) {
                if (mounted && searching) focus.requestFocus();
              });
            },
          ),
        ],
      ),
      body: SafeArea(
        top: false,
        child: Column(
          children: [
            if (searching)
              ColoredBox(
                color: const Color(0xff111111),
                child: TextField(
                  controller: search,
                  focusNode: focus,
                  textInputAction: TextInputAction.search,
                  style: const TextStyle(color: Colors.white),
                  onChanged: find,
                  onSubmitted: (value) =>
                      apply(label: platform, term: value.trim()),
                  decoration: const InputDecoration(
                    hintText: 'Search...',
                    hintStyle: TextStyle(color: Colors.white60),
                    border: InputBorder.none,
                    contentPadding: EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 10,
                    ),
                  ),
                ),
              ),
            Expanded(
              child: Stack(
                children: [
                  RefreshIndicator(
                    onRefresh: reload,
                    child: CustomScrollView(
                      controller: scroll,
                      keyboardDismissBehavior:
                          ScrollViewKeyboardDismissBehavior.onDrag,
                      physics: const AlwaysScrollableScrollPhysics(),
                      slivers: [
                        if (platforms.isNotEmpty)
                          SliverToBoxAdapter(
                            child: SizedBox(
                              height: 50,
                              child: ListView(
                                scrollDirection: Axis.horizontal,
                                padding: const EdgeInsets.symmetric(
                                  horizontal: 10,
                                  vertical: 6,
                                ),
                                children: [
                                  for (final p in <String?>[...platforms, null])
                                    Padding(
                                      padding: const EdgeInsets.only(right: 10),
                                      child: ChoiceChip(
                                        selected: p == platform,
                                        showCheckmark: false,
                                        label: Text(p ?? 'ALL'),
                                        shape: const StadiumBorder(),
                                        side: BorderSide.none,
                                        backgroundColor: const Color(
                                          0xffe5e5e5,
                                        ),
                                        selectedColor: const Color(0xffe50914),
                                        labelStyle: TextStyle(
                                          color: p == platform
                                              ? Colors.white
                                              : Colors.black,
                                          fontWeight: FontWeight.bold,
                                        ),
                                        onSelected: (_) =>
                                            apply(label: p, term: query),
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          ),
                        if (query.isNotEmpty)
                          SliverToBoxAdapter(
                            child: Align(
                              alignment: Alignment.centerLeft,
                              child: TextButton.icon(
                                onPressed: () =>
                                    apply(label: platform, term: ''),
                                icon: const Icon(Icons.close, size: 16),
                                label: Text(query),
                              ),
                            ),
                          ),
                        if (platform == null && query.isEmpty && widget.continueWatching != null)
                          widget.continueWatching!,
                        if (loading)
                          const SliverToBoxAdapter(child: CatalogueShimmer())
                        else if (failed)
                          status(
                            'Could not load catalogue. Tap to retry.',
                            reload,
                          )
                        else ...[
                          if (series.isNotEmpty) ...[
                            heading('Web Series'),
                            rail(series, hero: false),
                          ],
                          if (ui.showTrending && trending.isNotEmpty) ...[
                            heading('Trending'),
                            rail(trending, hero: true),
                          ],
                          if (movies.isNotEmpty) ...[
                            heading('Movies'),
                            SliverPadding(
                              padding: const EdgeInsets.symmetric(
                                horizontal: 10,
                              ),
                              sliver: SliverGrid.builder(
                                gridDelegate:
                                    SliverGridDelegateWithFixedCrossAxisCount(
                                      crossAxisCount: ui.movieColumns,
                                      crossAxisSpacing: 12,
                                      mainAxisSpacing: 12,
                                      mainAxisExtent: 214,
                                    ),
                                itemCount: movies.length,
                                itemBuilder: (_, i) => CatalogueTile(
                                  title: movies[i],
                                  height: 170,
                                  showRating: true,
                                  onTap: () => open(movies[i]),
                                ),
                              ),
                            ),
                          ],
                          if (series.isEmpty &&
                              movies.isEmpty &&
                              trending.isEmpty)
                            status(
                              platform == null && query.isEmpty
                                  ? 'No published titles yet.'
                                  : 'No titles found.',
                            ),
                          if (paging)
                            const SliverToBoxAdapter(child: CatalogueShimmer())
                          else if (pageError)
                            status(
                              'Could not load more movies. Retry',
                              nextPage,
                            )
                          else if (movies.isNotEmpty && !more)
                            status('No more movies'),
                        ],
                        if (widget.onSwitchCatalogue != null)
                          const SliverToBoxAdapter(child: SizedBox(height: 100)),
                      ],
                    ),
                  ),
                  if (resultsVisible) ...[
                    Positioned.fill(
                      child: GestureDetector(
                        behavior: HitTestBehavior.translucent,
                        onTap: hideSearch,
                      ),
                    ),
                    Align(
                      alignment: Alignment.topCenter,
                      child: ConstrainedBox(
                        constraints: const BoxConstraints(maxHeight: 300),
                        child: Material(
                          color: const Color(0xff111111),
                          child: finding
                              ? const LinearProgressIndicator()
                              : matches.isEmpty
                              ? ListTile(
                                  title: Text(
                                    searchError
                                        ? 'Search unavailable. Tap to retry.'
                                        : 'No matches',
                                    style: const TextStyle(color: Colors.white),
                                  ),
                                  onTap: searchError
                                      ? () => find(search.text)
                                      : null,
                                )
                              : ListView.builder(
                                  shrinkWrap: true,
                                  itemCount: matches.length,
                                  itemBuilder: (_, i) {
                                    final t = matches[i];
                                    return ListTile(
                                      leading: SizedBox(
                                        width: 40,
                                        height: 60,
                                        child: CatalogueImage(url: t.poster),
                                      ),
                                      title: Text(
                                        t.name,
                                        style: const TextStyle(
                                          color: Colors.white,
                                        ),
                                      ),
                                      onTap: () => open(t),
                                    );
                                  },
                                ),
                        ),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          ],
        ),
      ),
    );
  }
}


GlassQuality get _catalogueGlassQuality => sl.isRegistered<NavPrefs>()
    ? sl<NavPrefs>().glassQuality
    : NavPrefs.defaultGlassQuality;

/// Standalone series grid keeps its own back and scroll-to-top controls.
/// The existing remote glass switch styles this page as well as Catalogue Home.
class CatalogueSeeAllSeriesPage extends StatefulWidget {
  const CatalogueSeeAllSeriesPage({super.key, required this.items});
  final List<CuratedTitle> items;

  @override
  State<CatalogueSeeAllSeriesPage> createState() => _CatalogueSeeAllSeriesPageState();
}

class _CatalogueSeeAllSeriesPageState extends State<CatalogueSeeAllSeriesPage> {
  final _scroll = ScrollController();
  Timer? _poll;

  @override
  void initState() {
    super.initState();
    unawaited(AdminControlsSync.refresh());
    _poll = Timer.periodic(const Duration(minutes: 1), (_) {
      if (mounted && ModalRoute.of(context)?.isCurrent == true) {
        unawaited(AdminControlsSync.refresh());
      }
    });
  }

  @override
  void dispose() {
    _poll?.cancel();
    _scroll.dispose();
    super.dispose();
  }

  void _top() {
    if (_scroll.hasClients) {
      unawaited(_scroll.animateTo(0, duration: const Duration(milliseconds: 260),
        curve: Curves.easeOutCubic));
    }
  }

  @override
  Widget build(BuildContext context) => ValueListenableBuilder<CatalogueUiConfig>(
    valueListenable: CatalogueUiConfig.current,
    builder: (context, ui, _) {
      final glass = ui.glassBottom;
      return Scaffold(
        backgroundColor: Colors.black,
        extendBody: glass,
        appBar: AppBar(
          backgroundColor: const Color(0xffe50914),
          foregroundColor: Colors.white,
          title: Text(ui.seriesCount ? 'Web Series (${widget.items.length})' : 'Web Series'),
        ),
        body: SafeArea(
          bottom: !glass,
          child: GridView.builder(
            controller: _scroll,
            padding: EdgeInsets.fromLTRB(10, 10, 10,
              glass ? 96 + MediaQuery.viewPaddingOf(context).bottom : 10),
            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
              crossAxisCount: 3, crossAxisSpacing: 12, mainAxisSpacing: 12,
              mainAxisExtent: 214),
            itemCount: widget.items.length,
            itemBuilder: (_, i) => CatalogueTile(
              title: widget.items[i], height: 170, showRating: true,
              onTap: () => Navigator.of(context).push(
                DetailScreen.route(widget.items[i].item)),
            ),
          ),
        ),
        bottomNavigationBar: glass ? SafeArea(
          top: false,
          minimum: const EdgeInsets.fromLTRB(12, 0, 12, 12),
          child: Row(children: [
            Expanded(child: LayoutBuilder(builder: (context, constraints) =>
              _CatalogueGlassAction(
                label: 'Return to Home',
                icon: Icons.arrow_back_rounded,
                iconFirst: true,
                onTap: () { Navigator.of(context).maybePop(); },
                width: constraints.maxWidth,
                height: 54,
              ),
            )),
            const SizedBox(width: 8),
            GlassButton(
              icon: const Icon(Icons.vertical_align_top_rounded, color: Colors.white),
              label: 'Scroll to top',
              onTap: _top,
              width: 56,
              height: 56,
              quality: _catalogueGlassQuality,
              settings: liquidNavGlassSettings(0, glassVisibility: 0),
              isStationary: true,
            ),
          ]),
        ) : null,
      );
    },
  );
}


/// Rounded-square glass actions avoid the distorted, stretched oval lens
/// produced by the previous wide GlassButton. Motion is disabled on request.
class _CatalogueGlassAction extends StatefulWidget {
  const _CatalogueGlassAction({
    required this.label, required this.icon, required this.onTap,
    required this.width, required this.height,
    this.highlighted = false, this.iconFirst = false, this.iconOnly = false,
  });
  final String label;
  final IconData icon;
  final VoidCallback onTap;
  final double width, height;
  final bool highlighted, iconFirst, iconOnly;

  @override
  State<_CatalogueGlassAction> createState() => _CatalogueGlassActionState();
}

class _CatalogueGlassActionState extends State<_CatalogueGlassAction>
    with SingleTickerProviderStateMixin {
  late final AnimationController _motion = AnimationController(
    vsync: this, duration: const Duration(milliseconds: 1800),
  );
  bool _pressed = false;

  @override
  void didChangeDependencies() {
    super.didChangeDependencies();
    if (widget.highlighted && !MediaQuery.disableAnimationsOf(context)) {
      if (!_motion.isAnimating) _motion.repeat(reverse: true);
    } else {
      _motion.stop();
      _motion.value = 0;
    }
  }

  @override
  void dispose() {
    _motion.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final radius = BorderRadius.circular(widget.highlighted ? 15 : 18);
    final icon = Icon(widget.icon, color: Colors.white, size: 20);
    final text = Text(widget.label, overflow: TextOverflow.ellipsis,
      style: TextStyle(color: Colors.white, fontSize: widget.highlighted ? 13 : 15,
        fontWeight: FontWeight.w600));
    return Semantics(
      button: true,
      label: widget.label,
      child: AnimatedBuilder(
        animation: _motion,
        builder: (context, _) {
          final glow = widget.highlighted ? _motion.value : 0.0;
          return AnimatedScale(
            scale: _pressed ? .95 : 1,
            duration: MediaQuery.disableAnimationsOf(context)
                ? Duration.zero : const Duration(milliseconds: 160),
            child: ClipRRect(
              borderRadius: radius,
              child: Stack(children: [
                // Keep the existing liquid-glass renderer underneath the
                // rounded edge and interactive highlight, not an opaque fill.
                GlassButton(
                  icon: widget.iconOnly ? icon : Row(
                    mainAxisSize: MainAxisSize.min,
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: widget.iconFirst
                        ? [icon, const SizedBox(width: 8), text]
                        : [text, icon],
                  ),
                  label: widget.label,
                  onTap: widget.onTap,
                  width: widget.width,
                  height: widget.height,
                  quality: _catalogueGlassQuality,
                  settings: liquidNavGlassSettings(0, glassVisibility: 0),
                  shape: LiquidRoundedSuperellipse(borderRadius: widget.highlighted ? 15 : 18),
                  isStationary: true,
                ),
                Positioned.fill(child: IgnorePointer(child: DecoratedBox(
                  decoration: BoxDecoration(
                    borderRadius: radius,
                    gradient: LinearGradient(
                      begin: Alignment.topLeft,
                      end: Alignment.bottomRight,
                      colors: [Colors.white.withValues(alpha: .04 + glow * .12),
                        Colors.transparent],
                    ),
                    border: Border.all(
                      color: Colors.white.withValues(alpha: .23 + glow * .40),
                      width: widget.highlighted ? 1.3 : 1,
                    ),
                  ),
                ))),
                Positioned.fill(child: Material(
                  color: Colors.transparent,
                  child: InkWell(
                    borderRadius: radius,
                    excludeFromSemantics: true,
                    onHighlightChanged: (value) => setState(() => _pressed = value),
                    onTap: widget.onTap,
                  ),
                )),
              ]),
            ),
          );
        },
      ),
    );
  }
}
