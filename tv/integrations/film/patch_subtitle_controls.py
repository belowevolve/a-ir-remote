"""Integrate subtitle selection and timing with the 5.0 player."""

from pathlib import Path
import re
import zipfile

from patch_profile import Incompatible, method, run

ROOT = Path(__file__).resolve().parent
PLAYER = 'Lmov/film/PlayerActivity;'
SETTINGS = 'Lmov/film/SettingsActivity;'
REMOTE = 'Lmov/film/RemoteActivity;'
MENU_STYLE = 'Lmov/film/PlayerMenuStyle;'
FOUND = 'Lmov/film/SubsOnline$Found;'
STRING = 'Ljava/lang/String;'
LIST = 'Ljava/util/List;'
TAKE = f'takeOnline({FOUND}{STRING}Z{STRING})V'
SEARCH = f'search({STRING}ZII){LIST}'


def replace(text, old, new):
    if text.count(old) != 1:
        raise Incompatible('Subtitle patch anchor changed: ' + old.splitlines()[0].strip())
    return text.replace(old, new, 1)


def edit(text, signature, transform):
    match = method(text, signature)
    return text[:match.start()] + transform(match[0]) + text[match.end():]


def worker(tree, player, signature):
    classes = re.findall(r'new-instance \w+, Lmov/film/(PlayerActivity\$\d+);', method(player, signature)[0])
    if len(classes) != 1:
        raise Incompatible('Subtitle worker changed: ' + signature)
    return tree / (classes[0] + '.smali')


def panel(body):
    start = f'    iget-object v1, p0, {PLAYER}->cues:{LIST}'
    end = f'    iget-object v1, p0, {PLAYER}->savedId:{STRING}'
    old = body[body.index(start):body.index(end)]
    return replace(body, old, f'''    invoke-static {{}}, Lmov/film/Lang;->en()Z
    move-result v1
    invoke-static {{p0, v1}}, Lmov/film/SubtitleControls;->add({PLAYER}Z)V
    const/4 v2, 0x0

''')


def take_worker(owner):
    return f""".method public run()V
    .locals 6
    iget-object v0, p0, {owner}->this$0:{PLAYER}
    iget-object v1, p0, {owner}->val$one:{FOUND}
    iget v2, p0, {owner}->val$turn:I
    iget-object v3, p0, {owner}->val$label:{STRING}
    iget-object v4, p0, {owner}->val$copy:{STRING}
    iget-boolean v5, p0, {owner}->val$again:Z
    invoke-static/range {{v0 .. v5}}, Lmov/film/SubtitleSync;->take({PLAYER}{FOUND}I{STRING}{STRING}Z)V
    return-void
.end method"""


def merge_search(tree, manual):
    online = tree / 'SubsOnline.smali'
    source = online.read_text()
    if '.field static final PLUS:' in source:
        # v3+ sometimes takes 12 s to respond. Bound both the HTTP read and the join.
        plus = tree / 'SubsOnline$1.smali'
        timeout = hex(15_000)
        plus.write_text(replace(plus.read_text(), 'const/16 v4, 0x1770', f'const/16 v4, {timeout}'))
        online.write_text(edit(source, SEARCH, lambda body: replace(
            body, 'const-wide/16 v9, 0x1770', f'const-wide/16 v9, {timeout}')))

    # Use the same main-thread callback for early and final results. It rejects
    # stale searches when the video changes or the activity has been destroyed.
    owner = f'Lmov/film/{manual.stem};'
    callback = f'Lmov/film/{manual.stem}$1;'
    constructor = f'{callback}-><init>({owner}Z{LIST})V'
    text = manual.read_text()
    if constructor not in text:
        raise Incompatible('Online subtitle callback changed')
    interface = 'Ljava/util/function/Consumer;'
    text = replace(text, '.implements Ljava/lang/Runnable;',
                   f'.implements Ljava/lang/Runnable;\n.implements {interface}')
    text = replace(text, f'{{v0, v2, v3, v4}}, Lmov/film/SubsOnline;->{SEARCH}',
                   f'{{v0, v2, v3, v4, p0}}, Lmov/film/SubtitleSearch;->search({STRING}ZII{interface}){LIST}')
    manual.write_text(text + f'''
.method public accept(Ljava/lang/Object;)V
    .locals 2
    check-cast p1, {LIST}
    new-instance v0, {callback}
    const/4 v1, 0x1
    invoke-direct {{v0, p0, v1, p1}}, {constructor}
    iget-object v1, p0, {owner}->this$0:{PLAYER}
    invoke-virtual {{v1, v0}}, Landroid/app/Activity;->runOnUiThread(Ljava/lang/Runnable;)V
    return-void
.end method
''')


def subtitle_timing(player):
    player = edit(player, 'englishSubs()V', lambda _: """.method private englishSubs()V
    .locals 0
    return-void
.end method""")
    # Keep an existing correction on resume, but never transfer it to a new track.
    player = edit(player, f'pickOnline({FOUND}{STRING})V', lambda body: replace(body,
        '    const/4 v0, 0x0', f'    const/4 v0, 0x0\n    iput v0, p0, {PLAYER}->cueShift:I'))
    player = edit(player, 'resumeOnlineSubs()V', lambda body: replace(body,
        '    if-nez v2, :cond_5', f'    if-nez v2, :cond_5\n    iput v10, p0, {PLAYER}->cueShift:I'))
    # The online callback clears the offset before publishing cues. Only the
    # resume callback may supply a nonzero adjustment after a saved fit.
    setter = f'    iput p1, p0, {PLAYER}->cueShift:I'
    player = replace(player, setter, f'    if-eqz p1, :keep_nudge\n{setter}\n    :keep_nudge')

    # Both site and online downloads publish their cues through this main-thread setter.
    setter = f'    iput-object p1, p0, {PLAYER}->cues:{LIST}'
    player = replace(player, setter, setter +
        f'\n    invoke-static {{p0, p1}}, Lmov/film/SubtitleSync;->selected({PLAYER}{LIST})V')
    for signature in ('forgetSubtitles()V', 'onDestroy()V'):
        player = edit(player, signature, lambda body: re.sub(r'(    \.locals \d+\n)',
            rf'\1    invoke-static {{p0}}, Lmov/film/SubtitleSync;->cancel({PLAYER})V\n', body, count=1))
    return player


def speech_windows(tree):
    # Eight shorter samples keep early/late agreement checks within the TV decode budget.
    path = tree / 'Speech.smali'
    text = path.read_text()
    for name in ('fromHls', 'fromFile'):
        text = replace(text, f'.method private static {name}(', f'.method static {name}(')
    window_ms = 6_000
    for anchor, before, after in (
        ('.field static final WINDOW_MS:I = ', 90000, window_ms),
        ('const-wide/32 v8, ', 90000, window_ms),
        ('const-wide/32 v12, ', 90000, window_ms),
        ('const-wide/32 v0, ', 45000, window_ms // 2),
        ('const/16 v2, ', 9000, window_ms // 10),
        ('const/16 v1, ', 4500, window_ms // 20),
    ):
        text = replace(text, anchor + hex(before) + '\n', anchor + hex(after) + '\n')
    # Feed the decoder without waiting for each individual packet. Wait for
    # output only when input slots are full or the stream has ended.
    text = replace(text, '    const-wide/16 v12, 0x2710', '    const-wide/16 v12, 0x0')
    text = replace(text, '    :cond_a\n    move-object/from16 v23, v6',
                   '    :cond_a\n    const-wide/16 v12, 0x2710\n    move-object/from16 v23, v6')
    # HLS segments can start several seconds before the requested sample.
    # Preserve the first PTS for relative streams, but only submit the last
    # 100 ms of preroll to MediaCodec. Keep file seeks on the native path.
    text = replace(text, '    :cond_4\n    invoke-virtual {v10, v15, v6}, Lmov/film/Speech$Packets;->next(Ljava/nio/ByteBuffer;[J)I',
        """    :cond_4
    move-object/from16 v22, v15
    :air_packet
    invoke-virtual {v10, v15, v6}, Lmov/film/Speech$Packets;->next(Ljava/nio/ByteBuffer;[J)I""")
    text = replace(text, '    move-result v15\n\n    goto :goto_4', """    move-result v15
    if-ltz v15, :goto_4
    if-nez p4, :goto_4
    aget-wide v23, v6, v1
    if-eqz p3, :air_absolute
    cmp-long v25, v20, v16
    if-nez v25, :air_relative
    move-wide/from16 v20, v23
    :air_relative
    sub-long v23, v23, v20
    :air_absolute
    add-long v23, p1, v23
    const-wide/32 v25, 100000
    add-long v23, v23, v25
    iget-wide v12, v4, Lmov/film/Speech$Pcm;->start:J
    cmp-long v25, v23, v12
    const-wide/16 v12, 0x0
    if-gez v25, :goto_4
    move-object/from16 v15, v22
    invoke-virtual {v15}, Ljava/nio/Buffer;->clear()Ljava/nio/Buffer;
    goto :air_packet""")
    path.write_text(text)


def player_menus(tree, player):
    settings_path = tree / 'SettingsActivity.smali'
    settings = settings_path.read_text()
    first_row = (f'    invoke-direct {{p0, v3, v1, v4, v5}}, {SETTINGS}->'
                 'row(Ljava/lang/CharSequence;Ljava/lang/String;Ljava/lang/String;Ljava/lang/Runnable;)Landroid/view/View;')
    settings = edit(settings, 'playerRows()V', lambda body: replace(body, first_row, first_row + f'''

    invoke-static {{}}, Lmov/film/Lang;->en()Z
    move-result v0
    invoke-static {{p0, v0}}, {MENU_STYLE}->addSettings({SETTINGS}Z)V'''))
    settings_path.write_text(settings + f'''
.method airPlayerMenuToggle(Ljava/lang/CharSequence;ZLjava/lang/Runnable;)V
    .locals 1
    const-string v0, ""
    invoke-direct {{p0, p1, v0, p2, p3}}, {SETTINGS}->flip(Ljava/lang/CharSequence;Ljava/lang/String;ZLjava/lang/Runnable;)Landroid/view/View;
    return-void
.end method

.method airPlayerMenuChoice(Ljava/lang/CharSequence;[Ljava/lang/CharSequence;ILmov/film/Choice$Pick;)V
    .locals 7
    move-object v0, p0
    move-object v1, p1
    const-string v2, ""
    move-object v3, p2
    const/4 v4, 0x0
    move v5, p3
    move-object v6, p4
    invoke-direct/range {{v0 .. v6}}, {SETTINGS}->choice(Ljava/lang/CharSequence;Ljava/lang/String;[Ljava/lang/CharSequence;[Landroid/graphics/drawable/Drawable;ILmov/film/Choice$Pick;)Landroid/view/View;
    return-void
.end method

.method airRefreshPlayerMenuSettings()V
    .locals 0
    invoke-direct {{p0}}, {SETTINGS}->fill()V
    return-void
.end method
''')

    sheet_padding = '    invoke-virtual {v0, v3, v5, v2, v4}, Landroid/view/View;->setPadding(IIII)V'
    player = edit(player, 'sheet()Landroid/view/View;', lambda body: replace(body, sheet_padding,
        sheet_padding + f'\n    invoke-static {{v0}}, {MENU_STYLE}->styleSheet(Landroid/view/View;)V'))
    sheet_constructor = """    .locals 13

    new-instance v0, Landroid/widget/LinearLayout;

    invoke-direct {v0, p0}, Landroid/widget/LinearLayout;-><init>(Landroid/content/Context;)V"""
    sheet_position = '    invoke-virtual {v1, v0}, Landroid/view/View;->setLayoutParams(Landroid/view/ViewGroup$LayoutParams;)V'
    player = edit(player, 'sheet()Landroid/view/View;', lambda body: replace(
        replace(body, sheet_constructor, sheet_constructor.replace('Landroid/widget/LinearLayout;', 'Lmov/film/PlayerMenuStyle$Sheet;')),
        sheet_position, sheet_position + f'\n    invoke-static {{v1}}, {MENU_STYLE}->placeTvSheet(Landroid/view/View;)V'))
    bottom_padding = '    invoke-virtual {v0, v1, v2, v3, p1}, Landroid/view/View;->setPadding(IIII)V'
    player = edit(player, 'sheetBottom(I)V', lambda body: replace(body, bottom_padding, f'''
    invoke-static {{v0, p1}}, {MENU_STYLE}->bottomPadding(Landroid/view/View;I)I
    move-result p1
{bottom_padding}'''.lstrip('\n')))
    row_padding = '    invoke-virtual {v0, p2, v3, v5, v2}, Landroid/view/View;->setPadding(IIII)V'
    row_background = '    invoke-virtual {v0, p2}, Landroid/view/View;->setBackgroundResource(I)V'
    player = edit(player, 'row(Ljava/lang/String;ZILandroid/view/View$OnClickListener;)Landroid/view/View;',
        lambda body: replace(
            replace(body, row_background, f'    invoke-static {{v0, p2}}, {MENU_STYLE}->styleRowBackground(Landroid/view/View;I)V'),
            row_padding, row_padding + f'\n    invoke-static {{v0}}, {MENU_STYLE}->styleRow(Landroid/view/View;)V'))
    width = f'    invoke-direct {{p0, p3}}, {PLAYER}->pad(I)I'
    apply_width = '    iput v1, p2, Landroid/widget/FrameLayout$LayoutParams;->width:I'
    sheet_layout = f'    iget-object p2, p0, {PLAYER}->sheet:Landroid/widget/LinearLayout;\n\n' \
                   '    invoke-virtual {p2}, Landroid/view/View;->getLayoutParams()Landroid/view/ViewGroup$LayoutParams;'
    def open_sheet(body):
        body = replace(body, width,
            f'    invoke-static {{p0, p3}}, {MENU_STYLE}->sheetWidth(Landroid/content/Context;I)I\n'
            f'    move-result p3\n\n{width}')
        body = replace(body, sheet_layout, sheet_layout.replace('\n\n',
            f'\n    invoke-static {{p2}}, {MENU_STYLE}->refreshSheetBackground(Landroid/view/View;)V\n\n', 1))
        return replace(body, apply_width,
            f'    iget-object v2, p0, {PLAYER}->sheet:Landroid/widget/LinearLayout;\n'
            f'    invoke-static {{v2, v1}}, {MENU_STYLE}->limitTvSheetWidth(Landroid/view/View;I)I\n'
            f'    move-result v1\n\n{apply_width}')
    player = edit(player, 'openSheet(Landroid/view/View;Ljava/lang/String;I)V', open_sheet)

    # Keep refreshSubs and caption layout attached to the subtitle sheet.
    size_controls = f'''    sget-object v0, Lmov/film/SubsSize;->STEPS:Lmov/film/Foot$Steps;

    iget-object v1, p0, {PLAYER}->sizeCaption:Ljava/lang/Runnable;

    invoke-direct {{p0}}, {PLAYER}->subsOn()Z

    move-result v2

    invoke-direct {{p0, v0, v1, v2}}, {PLAYER}->showFoot(Lmov/film/Foot$Steps;Ljava/lang/Runnable;Z)V

'''
    player = edit(player, 'showSubsSize(Landroid/view/View;Z)V', lambda body: replace(
        replace(body, size_controls, ''), '    .locals 3', '    .locals 1'))
    player = player.replace('showSubsSize(Landroid/view/View;Z)V', 'trackSubtitleSheet(Landroid/view/View;Z)V')

    cast_note = '    invoke-virtual {v1, v6, v9}, Landroid/view/ViewGroup;->addView(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V'
    player = edit(player, 'build()Landroid/view/View;', lambda body: replace(body,
        f'{cast_note}\n\n    iget-object v1, p0, {PLAYER}->root:Landroid/widget/FrameLayout;\n\n'
        f'    iget-object v6, p0, {PLAYER}->castBox:Landroid/widget/LinearLayout;',
        f'{cast_note}\n    invoke-static {{p0, v1}}, {MENU_STYLE}->addCastControls({PLAYER}Landroid/widget/LinearLayout;)V\n\n'
        f'    iget-object v1, p0, {PLAYER}->root:Landroid/widget/FrameLayout;\n\n'
        f'    iget-object v6, p0, {PLAYER}->castBox:Landroid/widget/LinearLayout;'))
    finish = f'    invoke-direct {{p0}}, {PLAYER}->finishBuild()Landroid/view/View;\n\n    move-result-object v0'
    return edit(player, 'build()Landroid/view/View;', lambda body: replace(body, finish, finish +
        f'\n    invoke-static {{p0}}, {MENU_STYLE}->avoidCoveringControls({PLAYER})V'))


def player_chrome(tree, player, drawables):
    # Adjust the spacing on the controls themselves. The phone inset listener
    # still adds the full cutout and system insets to these base values.
    for signature, dimensions in (
        ('tvHead()Landroid/view/View;', (('v2', 48, 12), ('v4', 27, 12))),
        ('panel()Landroid/view/View;', (('v2', 48, 12), ('v4', 39, 12))),
        ('phoneHead()Landroid/view/View;', (('v2', 8, 6),)),
        ('phonePanel()Landroid/view/View;', (('v5', 14, 8),)),
        ('cornerChip()Landroid/view/View;', (('v1', 24, 12), ('v2', 48, 12))),
        ('cornerPlace()V', (('v1', 24, 12),)),
        ('placeSkip()V', (('v0', 56, 38),)),
        ('finishBuild()Landroid/view/View;', (('v2', 56, 38),)),
    ):
        for register, old, new in dimensions:
            player = edit(player, signature, lambda body: replace(body,
                f'    const/16 {register}, {old:#x}\n', f'    const/16 {register}, {new:#x}\n'))

    # Align the time labels to the bottom of the footer within its safe margin.
    clock_layout = '''    invoke-direct {v1, v6, v6}, Landroid/widget/LinearLayout$LayoutParams;-><init>(II)V

    invoke-virtual {v0, v2, v1}, Landroid/view/ViewGroup;->addView(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V'''
    player = edit(player, 'panel()Landroid/view/View;', lambda body: replace(body, clock_layout,
        clock_layout.replace('\n\n', '\n\n    const/16 v3, 0x50\n'
            '    iput v3, v1, Landroid/widget/LinearLayout$LayoutParams;->gravity:I\n\n', 1)))
    player = edit(player, 'finishBuild()Landroid/view/View;', lambda body: replace(body, '''    if-eqz v1, :cond_4

    const/16 v2, 0x10

    :cond_4
''', '''    if-eqz v1, :cond_4

    const/16 v2, 0x10
    goto :air_skip_margin

    :cond_4
    const/16 v2, 0xc

    :air_skip_margin
'''))

    # In these two routines 16 is also the vertical gravity, so use a separate register.
    def phone_sides(body, gravity, spacing, count):
        invoke = f'    invoke-direct {{p0, {gravity}}}, {PLAYER}->pad(I)I'
        if body.count(invoke) != count:
            raise Incompatible('Phone player padding changed')
        return body.replace(invoke, f'    const/16 {spacing}, 0xa\n'
                            f'    invoke-direct {{p0, {spacing}}}, {PLAYER}->pad(I)I')

    player = edit(player, 'phoneHead()Landroid/view/View;', lambda body: phone_sides(body, 'v5', 'v6', 1))
    player = edit(player, 'phonePanel()Landroid/view/View;', lambda body: phone_sides(body, 'v2', 'v4', 2))
    insets = tree / 'PlayerActivity$Api30$1.smali'
    callback = insets.read_text()
    for register, old, new in (('v2', 16, 10), ('v4', 8, 6), ('v5', 14, 8)):
        callback = replace(callback, f'    const/16 {register}, {old:#x}\n', f'    const/16 {register}, {new:#x}\n')
    insets.write_text(callback)

    bar = tree / 'Bar.smali'
    bar.write_text(replace(bar.read_text(), '    sget v14, Lmov/film/Palette;->NEON:I',
                           '    sget v14, Lmov/film/Palette;->ACCENT:I'))

    for signature, view, flag, resource, top in (
        ('build()Landroid/view/View;', 'v1', 'v6', drawables['player_top_scrim'], 1),
        ('finishBuild()Landroid/view/View;', 'v0', 'v4', drawables['player_scrim'], 0),
    ):
        player = edit(player, signature, lambda body: replace(body,
            f'    const {flag}, {resource}\n\n'
            f'    invoke-virtual {{{view}, {flag}}}, Landroid/view/View;->setBackgroundResource(I)V',
            f'    const/4 {flag}, {top:#x}\n'
            f'    invoke-static {{{view}, {flag}}}, {MENU_STYLE}->styleScrim(Landroid/view/View;Z)V'))
    player = edit(player, f'round(III{STRING}Landroid/view/View$OnClickListener;)Landroid/widget/ImageView;',
        lambda body: replace(body, '    invoke-virtual {v0, p3}, Landroid/view/View;->setBackgroundResource(I)V',
            f'    invoke-static {{v0, p3}}, {MENU_STYLE}->styleHudButton(Landroid/view/View;I)V'))
    player = edit(player, 'centre()Landroid/view/View;', lambda body: replace(body, '    return-object v0',
        f'    iget-object v1, v2, {PLAYER}->play:Landroid/widget/ImageView;\n'
        f'    invoke-static {{v0, v1}}, {MENU_STYLE}->stylePhoneTransport(Landroid/widget/LinearLayout;Landroid/view/View;)V\n'
        '    return-object v0'))
    for signature, label, tint in (
        ('tvHead()Landroid/view/View;', 'v3', 'v4'),
        ('phoneHead()Landroid/view/View;', 'v10', 'v12'),
    ):
        player = edit(player, signature, lambda body: replace(body,
            f'    invoke-virtual {{{label}, {tint}}}, Landroid/widget/TextView;->setTextColor(I)V',
            f'    invoke-virtual {{{label}, {tint}}}, Landroid/widget/TextView;->setTextColor(I)V\n'
            f'    invoke-static {{{label}}}, {MENU_STYLE}->setVideoTextShadow(Landroid/widget/TextView;)V'))
    source = f'    iput-object v0, p0, {PLAYER}->sourceTag:Landroid/widget/TextView;'
    player = edit(player, 'titleWithSource(Landroid/widget/LinearLayout;Landroid/widget/LinearLayout;)V',
        lambda body: replace(body, source,
            source + f'\n    invoke-static {{v0}}, {MENU_STYLE}->styleSourceBadge(Landroid/widget/TextView;)V'))

    foot = tree / 'Foot.smali'
    foot_text = edit(foot.read_text(), 'paint()V', lambda body: replace(body,
        '    invoke-virtual {v7, v8}, Landroid/widget/TextView;->setTextColor(I)V',
        f'    invoke-static {{v7, v8}}, {MENU_STYLE}->styleFootLabel(Landroid/widget/TextView;I)V'))
    foot.write_text(edit(foot_text, 'cell(IZ)Landroid/widget/LinearLayout;', lambda body: replace(body,
        '    invoke-virtual {p1, v2}, Landroid/widget/ImageView;->setImageTintList(Landroid/content/res/ColorStateList;)V',
        f'    invoke-static {{p1}}, {MENU_STYLE}->styleFootCheck(Landroid/widget/ImageView;)V')))

    for signature, view, tint, owner, setter, style in (
        (f'note({STRING})Landroid/widget/TextView;', 'v0', 'p1', 'TextView', 'setTextColor', 'styleNoteLabel'),
        (f'actionRow({STRING}ILandroid/view/View$OnClickListener;)Landroid/view/View;',
         'p3', 'p2', 'ImageView', 'setImageTintList', 'styleNoteIcon'),
        ('siteRow(Lmov/film/Source;I)Landroid/view/View;',
         'p2', 'v3', 'ImageView', 'setImageTintList', 'styleNoteIcon'),
    ):
        descriptor = f'Landroid/widget/{owner};'
        player = edit(player, signature, lambda body: replace(body,
            f'    invoke-virtual {{{view}, {tint}}}, {descriptor}->{setter}(Landroid/content/res/ColorStateList;)V',
            f'    invoke-static {{{view}}}, {MENU_STYLE}->{style}({descriptor})V'))
    player = edit(player, f'row({STRING}ZILandroid/view/View$OnClickListener;)Landroid/view/View;',
        lambda body: replace(body, '    invoke-virtual {p4, p3}, Landroid/widget/TextView;->setTextColor(I)V',
            f'    invoke-static {{p4, p3}}, {MENU_STYLE}->styleRowLabel(Landroid/widget/TextView;I)V\n'
            '    const/4 p3, 0x1\n'
            f'    invoke-static {{p4, p3}}, {MENU_STYLE}->setMenuTextShadow(Landroid/widget/TextView;Z)V'))
    return player


def player_episodes(player, drawables):
    player = edit(player, 'across(I)I', lambda body: replace(body, '    .locals 5\n', '''    .locals 5

    invoke-static {}, Lmov/film/Look;->phone()Z
    move-result v0
    if-nez v0, :air_phone_columns
    const/4 v0, 0x2
    return v0

    :air_phone_columns
'''))
    player = edit(player, 'episodes(Landroid/view/View;)V', lambda body: replace(body,
        '    const/16 v4, 0x280\n', '''    invoke-static {}, Lmov/film/Look;->phone()Z
    move-result v4
    if-nez v4, :air_phone_episode_width
    const/16 v4, 0x1e0
    goto :air_episode_width

    :air_phone_episode_width
    const/16 v4, 0x280
    :air_episode_width
'''))
    width = '    iput v4, v1, Landroid/widget/FrameLayout$LayoutParams;->width:I'
    player = edit(player, 'episodes(Landroid/view/View;)V', lambda body: replace(body, width,
        f'    iget-object p1, p0, {PLAYER}->sheet:Landroid/widget/LinearLayout;\n'
        f'    invoke-static {{p1, v4}}, {MENU_STYLE}->limitTvSheetWidth(Landroid/view/View;I)I\n'
        f'    move-result v4\n\n{width}'))
    player = edit(player, f'episodeTile({STRING}IIIZLandroid/view/View$OnClickListener;)Landroid/view/View;',
        lambda body: replace(body, '''    if-eqz p5, :cond_0

    const v3, {menu_item_on}

    goto :goto_0

    :cond_0
    const v3, {pick_cell}

    :goto_0
    invoke-virtual {{v0, v3}}, Landroid/view/View;->setBackgroundResource(I)V'''.format_map(drawables),
            f'    invoke-static {{v0, p5}}, {MENU_STYLE}->styleMenuCell(Landroid/view/View;Z)V'))
    background = f'    invoke-static {{v4, v10}}, {MENU_STYLE}->styleMenuCell(Landroid/view/View;Z)V'
    def season_tabs(body):
        body = replace(body, '''    if-eqz v10, :cond_2

    const v5, {sheet_cell_on}

    goto :goto_2

    :cond_2
    const v5, {sheet_cell}

    :goto_2
    invoke-virtual {{v4, v5}}, Landroid/view/View;->setBackgroundResource(I)V

    if-eqz v10, :cond_3

    move v5, v9

    goto :goto_3

    :cond_3
    sget v5, Lmov/film/Palette;->TEXT:I

    :goto_3'''.format_map(drawables), background + '\n\n    sget v5, Lmov/film/Palette;->TEXT:I')
        body = replace(body, '''    if-eqz v10, :cond_7

    const v5, {pick_tab_on}

    goto :goto_5

    :cond_7
    const v5, {pick_tab}

    :goto_5
    invoke-virtual {{v4, v5}}, Landroid/view/View;->setBackgroundResource(I)V'''.format_map(drawables), background)
        return replace(body, '''    if-eqz v10, :cond_4

    goto :goto_4

    :cond_4
    sget v9, Lmov/film/Palette;->ACCENT:I

    :goto_4''', '    sget v9, Lmov/film/Palette;->LIT:I')

    return edit(player, 'showSeason(IZ)V', season_tabs)


def player_reviews(player, drawables):
    open_sheet = f'    invoke-direct {{p0, p1, v0, v1}}, {PLAYER}->openSheet(Landroid/view/View;{STRING}I)V'
    load_reviews = f'    invoke-direct {{p0}}, {PLAYER}->moreComments()V'
    player = edit(player, 'talk(Landroid/view/View;)V', lambda body: replace(
        replace(body, open_sheet, open_sheet + f'''

    invoke-direct {{p0}}, {PLAYER}->sheetOpen()Z
    move-result v0
    if-eqz v0, :air_reviews_done
    iget-object v0, p0, {PLAYER}->sheet:Landroid/widget/LinearLayout;
    iget-object v1, p0, {PLAYER}->talkKey:Landroid/widget/ImageView;
    invoke-static {{v0, v1}}, {MENU_STYLE}->setReviewsSheet(Landroid/view/View;Landroid/view/View;)V'''),
        load_reviews, load_reviews + '\n\n    :air_reviews_done'))
    player = edit(player, 'more()Landroid/widget/TextView;', lambda body: replace(body, f'''    const v2, {drawables['menu_item']}

    invoke-virtual {{v0, v2}}, Landroid/view/View;->setBackgroundResource(I)V''',
        f'    invoke-static {{v0, v1}}, {MENU_STYLE}->styleMenuCell(Landroid/view/View;Z)V\n'
        '    const/4 v2, 0x1\n'
        f'    invoke-static {{v0, v2}}, {MENU_STYLE}->setMenuTextShadow(Landroid/widget/TextView;Z)V'))
    note_color = '''    sget v4, Lmov/film/Palette;->NOTE:I

    invoke-virtual {v0, v4}, Landroid/widget/TextView;->setTextColor(I)V'''
    player = edit(player, 'sheet()Landroid/view/View;', lambda body: replace(body, note_color, note_color +
        '\n    const/4 v4, 0x1\n'
        f'    invoke-static {{v0, v4}}, {MENU_STYLE}->setMenuTextShadow(Landroid/widget/TextView;Z)V'))
    return edit(player, 'closeSheet()V', lambda body: replace(body, '    :cond_0\n', f'''    :cond_0
    iget-object v0, p0, {PLAYER}->sheet:Landroid/widget/LinearLayout;
    invoke-static {{v0}}, {MENU_STYLE}->clearReviewsHighlight(Landroid/view/View;)V

'''))


def keep_subtitle_search_open(tree, player):
    row = tree / 'PlayerActivity$112.smali'
    row.write_text(edit(row.read_text(), 'onClick(Landroid/view/View;)V', lambda body: replace(body,
        f'    invoke-virtual {{p1}}, {PLAYER}->closeSheet()V\n\n'
        f'    iget-object p1, p0, Lmov/film/{row.stem};->this$0:{PLAYER}\n\n', '')))

    # Native search stores its result before this callback. Refill the existing
    # subtitle sheet, whose refresh guard also respects Back and menu changes.
    return edit(player, f'showOnline(Landroid/view/View;{LIST})V', lambda _: f'''.method private showOnline(Landroid/view/View;{LIST})V
    .locals 0

    invoke-direct {{p0}}, {PLAYER}->refreshSubs()V
    return-void
.end method''')


def remote_menus(tree, player, drawables):
    remote_path = tree / 'RemoteActivity.smali'
    remote = remote_path.read_text()
    settings_foot = '''    const-string v0, "subs"

    invoke-virtual {v0, p1}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z

    move-result p1

    if-eqz p1, :cond_4

    goto :goto_2

'''
    sheet_padding = '    invoke-virtual {v4, v6, v8, v9, v10}, Landroid/view/View;->setPadding(IIII)V'
    window_background = (f"    const v0, {drawables['panel_bg']}\n\n"
                         '    invoke-virtual {p1, v0}, Landroid/view/Window;->setBackgroundDrawableResource(I)V')
    set_width = '    invoke-virtual {p1, v2, v11}, Landroid/view/Window;->setLayout(II)V'
    def open_list(body):
        body = replace(body, settings_foot, '')
        body = replace(body, '    :cond_4\n    iput-object v6', '    iput-object v6')
        body = replace(body, sheet_padding, sheet_padding +
                       f'\n    invoke-static {{v4}}, {MENU_STYLE}->styleRemoteSheet(Landroid/view/View;)V')
        body = replace(body, window_background,
                       f'    invoke-static {{p1}}, {MENU_STYLE}->clearWindowSurface(Landroid/view/Window;)V')
        if body.count(set_width) != 2:
            raise Incompatible('Remote menu widths changed')
        return body.replace(set_width, f'    invoke-static {{v4, v2}}, {MENU_STYLE}->remoteWidth(Landroid/view/View;I)I\n'
                            f'    move-result v2\n{set_width}')
    remote = edit(remote, f'openList({STRING})V', open_list)
    padding = '    invoke-virtual {v0, v4, v5, v3, v2}, Landroid/view/View;->setPadding(IIII)V'
    background = '    invoke-virtual {v0, v3}, Landroid/view/View;->setBackgroundResource(I)V'
    remote = edit(remote, 'row(Ljava/lang/String;ZILandroid/view/View$OnClickListener;)Landroid/view/View;',
        lambda body: replace(
            replace(
                replace(body, background, f'    invoke-static {{v0, v3}}, {MENU_STYLE}->styleRowBackground(Landroid/view/View;I)V'),
                '    move p3, p1', '    sget p3, Lmov/film/Palette;->TEXT:I'),
            padding, padding + f'\n    invoke-static {{v0}}, {MENU_STYLE}->styleRemoteRow(Landroid/view/View;)V'))

    def subtitle_rows(body):
        start = body.index('    const-string v0, "nudge"')
        end = body.index('    const-string v0, "found"')
        return body[:start] + f'''    iget-object v0, p0, {REMOTE}->sheetList:Landroid/widget/LinearLayout;
    invoke-static {{p0, p1, v0}}, Lmov/film/SubtitleControls;->addRemoteRows({REMOTE}Lorg/json/JSONObject;Landroid/widget/LinearLayout;)V
    const/4 v1, 0x0

''' + body[end:]
    remote = edit(remote, 'subsTailRows(Lorg/json/JSONObject;)V', subtitle_rows)
    remote_path.write_text(remote + f'''
.method varargs airRemoteCommand(Ljava/lang/String;[Ljava/lang/Object;)V
    .locals 1
    invoke-static {{p1, p2}}, {REMOTE}->ask(Ljava/lang/String;[Ljava/lang/Object;)Lorg/json/JSONObject;
    move-result-object v0
    invoke-direct {{p0, v0}}, {REMOTE}->send(Lorg/json/JSONObject;)V
    return-void
.end method

.method airRemoteRow(Ljava/lang/String;Landroid/view/View$OnClickListener;)Landroid/view/View;
    .locals 1
    const/4 v0, 0x0
    invoke-direct {{p0, p1, v0, v0, p2}}, {REMOTE}->row(Ljava/lang/String;ZZLandroid/view/View$OnClickListener;)Landroid/view/View;
    move-result-object v0
    return-object v0
.end method

.method airRemotePlayer()Lorg/json/JSONObject;
    .locals 1
    iget-object v0, p0, {REMOTE}->player:Lorg/json/JSONObject;
    return-object v0
.end method

.method airRemoteExecutor()Ljava/util/concurrent/ExecutorService;
    .locals 1
    iget-object v0, p0, {REMOTE}->io:Ljava/util/concurrent/ExecutorService;
    return-object v0
.end method
''')
    nudge = '''    if-lez v2, :cond_1d

    goto :goto_5

    :cond_1d
    const/16 v1, -0x1f4

    :goto_5
    invoke-direct {v0, v1}, Lmov/film/PlayerActivity;->nudgeCues(I)V
'''
    player = edit(player, f'remoteDo({STRING}Lorg/json/JSONObject;){STRING}', lambda body: replace(
        body, nudge, f'    invoke-static {{v0, v2}}, Lmov/film/SubtitleControls;->remoteShift({PLAYER}I)V\n'))
    dispatch = '    :cond_0\n    invoke-virtual {v1, v0}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z'
    player = edit(player, 'remote(Landroid/content/Context;Lorg/json/JSONObject;)Lorg/json/JSONObject;',
        lambda body: replace(body, dispatch, f'''    :cond_0
    invoke-static {{v2, v0, p1}}, Lmov/film/RemoteSubtitlePicker;->handle({PLAYER}{STRING}Lorg/json/JSONObject;)Lorg/json/JSONObject;
    move-result-object v7
    if-eqz v7, :air_regular_remote
    return-object v7
    :air_regular_remote
    invoke-virtual {{v1, v0}}, Ljava/lang/String;->equals(Ljava/lang/Object;)Z'''))
    state = '''    const-string v5, "nudge"

    invoke-virtual {v1, v5, v6}, Lorg/json/JSONObject;->put(Ljava/lang/String;Z)Lorg/json/JSONObject;'''
    return edit(player, 'remoteState(I)Lorg/json/JSONObject;', lambda body: replace(body, state, state + f'''

    const-string v5, "matchLine"
    invoke-virtual {{v1, v5, v6}}, Lorg/json/JSONObject;->put(Ljava/lang/String;Z)Lorg/json/JSONObject;

    const-string v5, "shiftMs"
    iget v6, v0, {PLAYER}->cueShift:I
    invoke-virtual {{v1, v5, v6}}, Lorg/json/JSONObject;->put(Ljava/lang/String;I)Lorg/json/JSONObject;'''))


def patch_tree(tree, drawables):
    path = tree / 'PlayerActivity.smali'
    player = path.read_text()
    take = worker(tree, player, TAKE)
    manual = worker(tree, player, 'onlineSubs(Landroid/view/View;Z)V')
    take.write_text(edit(take.read_text(), 'run()V', lambda _: take_worker(f'Lmov/film/{take.stem};')))
    merge_search(tree, manual)

    subs = tree / 'Subs.smali'
    def current_cue(body):
        start = body.index('    :cond_2\n')
        end = body.index('    :cond_4\n')
        # A previous overlapping cue must not reappear after the newest cue ends.
        return body[:start] + f'''    :cond_2
    if-ltz v2, :cond_4
    invoke-interface {{p0, v2}}, {LIST}->get(I)Ljava/lang/Object;
    move-result-object v3
    check-cast v3, Lmov/film/Subs$Cue;
    iget v4, v3, Lmov/film/Subs$Cue;->to:I
    if-ge p1, v4, :cond_4
    iget-object v0, v3, Lmov/film/Subs$Cue;->text:{STRING}
    return-object v0

''' + body[end:]
    subs.write_text(edit(subs.read_text(), f'at({LIST}I){STRING}', current_cue))
    player = replace(player, '.field private subsTurn:I', '.field private volatile subsTurn:I\n'
                     '.field private airSubtitlePickerOpen:Z\n.field airSync:Lmov/film/SubtitleSync;')
    speech_windows(tree)
    player = subtitle_timing(player)
    player = edit(player, 'subsTail(Landroid/view/View;)V', panel)
    player = edit(player, 'onKeyDown(ILandroid/view/KeyEvent;)Z', lambda body: replace(body, '    .locals 4\n', f'''    .locals 4

    invoke-virtual {{p0, p2}}, {PLAYER}->airSubtitlePickerMediaKey(Landroid/view/KeyEvent;)Z
    move-result v0
    if-eqz v0, :air_normal_player_keys
    return v0
    :air_normal_player_keys
'''))
    player = edit(player, 'inSheet(ILandroid/view/KeyEvent;)Z', lambda body: replace(body, '    :cond_2\n', '''    :cond_2
    invoke-static {p1, v0}, Lmov/film/SubtitleControls;->moveFocus(ILandroid/view/View;)Z
    move-result v1
    if-eqz v1, :air_sheet_keys
    return v2
    :air_sheet_keys

'''))
    def playback_clock(body):
        start = body.index(f'    iget v1, p0, {PLAYER}->scrubTo:I')
        end = body.index(f'    iget v2, p0, {PLAYER}->cueShift:I')
        body = body[:start] + f'''    invoke-direct {{p0}}, {PLAYER}->position()I
    move-result v1

''' + body[end:]
        return replace(body, '    const-wide/16 v2, 0xc8', '    const-wide/16 v2, 0x50')
    player = edit(player, 'beat()V', playback_clock)
    # Opening the results list must not download and try to align every candidate.
    def clear_vet(body):
        clear = '    invoke-interface {p1}, Ljava/util/Map;->clear()V'
        return body[:body.rindex(clear) + len(clear)] + '\n\n    return-void\n.end method'

    player = edit(player, f'vetOnline({STRING}{STRING}{LIST})V', clear_vet)
    player = player_menus(tree, player)
    player = player_chrome(tree, player, drawables)
    player = player_episodes(player, drawables)
    player = player_reviews(player, drawables)
    player = keep_subtitle_search_open(tree, player)
    player = remote_menus(tree, player, drawables)
    path.write_text(player + '\n' + (ROOT / 'subtitles.smali').read_text())


def drawable_ids(tree):
    return dict(re.findall(r'^\.field public static final (\w+):I = (0x[0-9a-f]+)$',
                           (tree / 'R$drawable.smali').read_text(), re.M))


def compile_adapter(work, build, java, android, env, drawables):
    classes, dex = work / 'classes', work / 'dex'
    classes.mkdir()
    dex.mkdir()
    # Javac needs declarations for the upstream DEX types. Only the adapters ship.
    resource_fields = '\n'.join(f'static final int {name} = {value};' for name, value in drawables.items())
    stubs = {
        'R': f'final class R {{ static final class drawable {{ {resource_fields} }} }}',
        'PlayerActivity': '''public class PlayerActivity extends android.app.Activity {
            native boolean airHasSubtitleCues();
            native int airSubtitleShift();
            native List<Subs.Cue> airSubtitleCues();
            native int airSubtitlePosition();
            native android.view.View airSubtitlePanel();
            native android.view.View airSubtitleSkipPrompt();
            native android.view.View[] airSubtitlePlayerControls();
            native android.view.View[] airMenuChrome();
            native void airSubtitlePickerOpen(boolean open);
            native boolean airSubtitlePlayWhenReady();
            native void airSubtitlePlayback(boolean play);
            native void scrub(int shift);
            native void toggle();
            native android.view.View airSubtitleRow(String label, android.view.View.OnClickListener click);
            native void airAddSubtitleRow(android.view.View view);
            native void airShiftSubtitles(int shift);
            native void airSetSubtitleShift(int shift);
            SubtitleSync airSync;
            native String airSubtitleVideo();
            native int airSubtitleDuration();
            native Align.Side airSpeechSide(String video);
            native boolean airSpeechBlocked(Align.Side side);
            native SubsOnline.Found airSubtitleChoice();
            native SubsSync.Fit airSubtitleFit();
            native void airSpeechProgress(String text);
            native void say(String text);
            native void airApplyFit(List<?> cues, SubsSync.Fit fit);
            native int airSubtitleTurn();
            native void airShowSubtitles(int turn, SubsOnline.Found choice, String label, String video,
                boolean again, List<?> cues, String message, boolean partial, boolean later, SubsSync.Fit fit);
        }''',
        'SettingsActivity': '''public class SettingsActivity extends android.app.Activity {
            native void airPlayerMenuToggle(CharSequence label, boolean enabled, Runnable action);
            native void airPlayerMenuChoice(CharSequence label, CharSequence[] choices, int index, Choice.Pick pick);
            native void airRefreshPlayerMenuSettings();
        }''',
        'RemoteActivity': '''public class RemoteActivity extends android.app.Activity {
            native void airRemoteCommand(String command, Object... args);
            native android.view.View airRemoteRow(String label, android.view.View.OnClickListener click);
            native org.json.JSONObject airRemotePlayer();
            native java.util.concurrent.ExecutorService airRemoteExecutor();
        }''',
        'Remote': '''final class Remote {
            static native org.json.JSONObject ask(android.content.Context context, org.json.JSONObject request) throws Exception;
        }''',
        'Choice': 'final class Choice { interface Pick { void pick(int index); } }',
        'DynamicTheme': '''final class DynamicTheme {
            static native void playerStyle(android.view.View view, java.util.function.Consumer<android.view.View> style);
            static native void playerText(android.widget.TextView view, java.util.function.IntSupplier color);
            static native android.graphics.drawable.Drawable drawable(android.content.Context context, int id);
        }''',
        'Palette': 'final class Palette { static int CARD, TEXT, TEXT_DIM, NOTE, LIT, EDGE, ACCENT, ACCENT_HOT; }',
        'Look': 'final class Look { static native boolean phone(); }',
        'Subs': 'final class Subs { static final class Cue { public int from, to; public String text; } }',
        'SubsOnline': '''final class SubsOnline {
            static final class Found {
                double fps;
                Found(String language, String url, String release, boolean cam, double fps) {}
            }
            static native List<Found> search(String imdb, boolean movie, int season, int episode);
            static native List<?> load(Found choice) throws java.io.IOException;
        }''',
        'Align': '''final class Align {
            static final class Side {
                String url, ua;
                java.util.Map<String, String> headers;
                boolean slow;
                Side(String url, java.util.Map<String, String> headers, String ua) {}
            }
            static final class Clip {
                List<String> segments;
                static native Clip open(android.content.Context context, Side side, String tag, Job job);
                native void close();
            }
            static final class Job { Job(long limit) {} native void cancel(); native boolean isCancelled(); }
        }''',
        'Vad': '''final class Vad implements AutoCloseable {
            static native Vad open(int mode);
            public native void close();
        }''',
        'Ten': '''final class Ten implements AutoCloseable {
            static native Ten open();
            public native void close();
        }''',
        'Speech': '''final class Speech {
            static native String audioOnly(String url);
            static native long start(int index, long duration);
            static native boolean[] fromHls(android.content.Context context, Align.Clip clip, long start,
                Vad vad, Ten ten, Align.Job job) throws java.io.IOException;
            static native boolean[] fromFile(android.content.Context context, Align.Side side, long start,
                Vad vad, Ten ten, Align.Job job) throws java.io.IOException;
            interface Progress { void at(int done, int total); }
        }''',
        'SubsSpeech': '''final class SubsSpeech {
            static final class Window {
                int fromMs;
                boolean[] speech;
                Window(int from, boolean[] speech) {}
            }
        }''',
        'SubsSync': '''final class SubsSync {
            static final class Fit {
                boolean ok; int shiftMs; double score;
                Fit(double rate, int offset, double score, boolean ok, String why) {}
            }
            static native double[] rates(double fps);
            static native List<?> apply(List<?> cues, Fit fit);
        }''',
        'Diag': 'final class Diag { public static native void e(String message, Throwable failure); }',
        'Lang': 'final class Lang { static native boolean en(); }',
    }
    sources = []
    for name, declaration in stubs.items():
        source = work / f'{name}.java'
        source.write_text(f'package mov.film; import java.util.List; {declaration}')
        sources.append(source)
    adapters = ('SpeechTiming', 'SpeechSamples', 'SubtitleSync', 'SubtitleControls', 'SubtitleSearch', 'PlayerMenuStyle', 'RemoteSubtitlePicker')
    run([java.with_name('javac'), '--release', '8', '-cp', android, '-d', classes,
         *(ROOT / f'{name}.java' for name in adapters), *sources], env)
    stub_jar = work / 'stubs.jar'
    program = []
    with zipfile.ZipFile(stub_jar, 'w') as archive:
        for cls in classes.rglob('*.class'):
            if cls.stem.split('$')[0] in adapters:
                program.append(cls)
            else:
                archive.write(cls, cls.relative_to(classes))
    run([build / 'd8', '--min-api', '24', '--lib', android, '--classpath', stub_jar, '--output', dex, *program], env)
    return dex / 'classes.dex'
