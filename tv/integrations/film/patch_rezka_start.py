"""Shorten the Premium file-size probe and silent HDRezka startup fallback."""
from patch_profile import Incompatible, method

SIZE_PARAMS = 'Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;'
SIZE = f'size({SIZE_PARAMS})J'
SIZE_WITH_TIMEOUTS = f'size({SIZE_PARAMS}II)J'


def replace_once(text, before, after):
    if text.count(before) != 1:
        raise Incompatible('HDRezka startup code changed: ' + before.splitlines()[-1].strip())
    return text.replace(before, after)


def patch_tree(tree):
    rezka_path = tree / 'RezkaSource.smali'
    http_path = tree / 'Http.smali'
    player_path = tree / 'PlayerActivity.smali'
    early_path = tree / 'PlayerActivity$5.smali'
    rezka = rezka_path.read_text()
    http = http_path.read_text()
    player = player_path.read_text()
    early = early_path.read_text()

    # Keep the existing size check and its unknown-length handling. Other users
    # of Http.size continue to use their original timeouts.
    unmask = method(rezka, 'unmask(Ljava/util/List;Z)Ljava/util/List;')
    check = replace_once(
        unmask[0],
        f'    invoke-static {{v0, v2, v3}}, Lmov/film/Http;->{SIZE}',
        f'''    const/16 v4, 0x7d0
    const/16 v5, 0x9c4
    invoke-static {{v0, v2, v3, v4, v5}}, Lmov/film/Http;->{SIZE_WITH_TIMEOUTS}''',
    )
    rezka = rezka[:unmask.start()] + check + rezka[unmask.end():]

    size = method(http, SIZE)
    size_code = replace_once(size[0], SIZE, SIZE_WITH_TIMEOUTS)
    size_code = replace_once(
        size_code, '    const/16 v0, 0x3a98\n\n    :try_start_1',
        '    move/from16 v0, p3\n\n    :try_start_1',
    )
    size_code = replace_once(
        size_code,
        '    const/16 v0, 0x4e20\n\n    invoke-virtual {v11, v0}, Ljava/net/URLConnection;->setReadTimeout',
        '    move/from16 v0, p4\n\n    invoke-virtual {v11, v0}, Ljava/net/URLConnection;->setReadTimeout',
    )
    size_code = replace_once(
        size_code, '    const/16 v14, 0x3a98\n\n    const/16 v15, 0x4e20',
        '    move/from16 v14, p3\n\n    move/from16 v15, p4',
    )
    defaults = f'''.method public static {SIZE}
    .locals 2
    const/16 v0, 0x3a98
    const/16 v1, 0x4e20
    invoke-static {{p0, p1, p2, v0, v1}}, Lmov/film/Http;->{SIZE_WITH_TIMEOUTS}
    move-result-wide v0
    return-wide v0
.end method

'''
    http = http[:size.start()] + defaults + size_code + http[size.end():]

    # The existing callback only switches if playback has received no data and
    # the mirror race has a different winner. Give HDRezka an earlier check
    # while keeping the regular callback in case the winner arrives later.
    opened = method(player, 'open(Ljava/lang/String;)V')
    early_post = (
        '    const-wide/16 v3, 0xdac\n\n'
        '    invoke-virtual {v1, v2, v3, v4}, Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z'
    )
    open_code = replace_once(
        opened[0], early_post,
        '''    invoke-direct {p0}, Lmov/film/PlayerActivity;->site()Lmov/film/Source;
    move-result-object v3
    instance-of v3, v3, Lmov/film/RezkaSource;
    if-eqz v3, :air_regular_mirror_check
    const-wide/16 v3, 0x5dc
    invoke-virtual {v1, v2, v3, v4}, Landroid/os/Handler;->postDelayed(Ljava/lang/Runnable;J)Z

    :air_regular_mirror_check
''' + early_post,
    )
    player = player[:opened.start()] + open_code + player[opened.end():]
    early = replace_once(early, r' \u0437\u0430 3.5 \u0441 ', ' ')

    rezka_path.write_text(rezka)
    http_path.write_text(http)
    player_path.write_text(player)
    early_path.write_text(early)
