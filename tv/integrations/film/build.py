#!/usr/bin/env python3
"""Build personal film.mov APKs for manual installation."""
import argparse
from contextlib import ExitStack
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

import patch_badges
import patch_clean_artwork
import patch_favorites
import patch_media_session
import patch_player_lifecycle
import patch_profile
import patch_rezka_start
import patch_subtitle_controls
import patch_video_lifecycle
from add_updater import validate_film_key
from patch_profile import run

ROOT = Path(__file__).resolve().parent
PROJECT = ROOT.parents[2]


def film_version(build, source, env):
    badging = run([build / 'aapt2', 'dump', 'badging', source], env)
    package = re.search(r"^package: name='mov\.film' .*?versionName='([^']+)'", badging, re.M)
    if not package or package[1] not in ('4.1', '4.2', '5.0'):
        raise patch_profile.Incompatible('Expected film.mov 4.1, 4.2 or 5.0')
    return package[1]


def allow_grid_focus_zoom(tree):
    path = tree / 'mov/film/MainActivity.smali'
    text = path.read_text()
    grid = patch_profile.method(text, 'buildGrid()Landroid/view/View;')
    clip = ('    iget-object v2, v0, Lmov/film/MainActivity;->gridBox:Landroid/widget/LinearLayout;\n\n'
            '    invoke-virtual {v2, v3}, Landroid/view/ViewGroup;->setClipChildren(Z)V\n\n'
            '    new-instance v2, Lmov/film/MainActivity$Feed;')
    if grid[0].count(clip) == 1:
        # Let the focused poster draw across row bounds and into the grid's padding.
        unclipped = clip.replace(
            '    invoke-virtual {v2, v3}, Landroid/view/ViewGroup;->setClipChildren(Z)V',
            '    const/4 v3, 0x0\n\n'
            '    invoke-virtual {v2, v3}, Landroid/view/ViewGroup;->setClipChildren(Z)V\n\n'
            '    invoke-virtual {v2, v3}, Landroid/view/ViewGroup;->setClipToPadding(Z)V',
        )
        path.write_text(text[:grid.start()] + grid[0].replace(clip, unclipped) + text[grid.end():])


def patch_tv_player(tree):
    player = tree / 'mov/film/PlayerActivity.smali'
    text, _ = patch_player_lifecycle.patch(player.read_text(), record_recipe=False)
    text, _ = patch_media_session.patch(text, record_recipe=False)
    text, _ = patch_video_lifecycle.player_patch(text, record_recipe=False)
    player.write_text(text)

    renderer = tree / (patch_video_lifecycle.RENDERER[1:-1] + '.smali')
    text, _ = patch_video_lifecycle.renderer_patch(renderer.read_text(), record_recipe=False)
    renderer.write_text(text)


def patch_tv_seek(tree):
    player = tree / 'mov/film/PlayerActivity.smali'
    text = player.read_text()
    changes = {
        'scrub(I)V': [('    const-wide/16 v1, 0x190', '    const-wide/16 v1, 0x96')],
        'hop(Landroid/view/KeyEvent;)I': [('    const/16 v0, 0xe', '    const/16 v0, 0x6'),
                                        ('    const/4 v0, 0x5', '    const/4 v0, 0x2')],
        'commitScrub()V': [(
            '    int-to-long v3, v2\n\n'
            '    invoke-interface {v0, v3, v4}, Landroidx/media3/common/Player;->seekTo(J)V',
            # Limit snapping to 1.5 s and restore exact seeking for resume and MediaSession.
            '    new-instance v1, Landroidx/media3/exoplayer/SeekParameters;\n'
            '    const-wide/32 v3, 0x16e360\n'
            '    invoke-direct {v1, v3, v4, v3, v4}, Landroidx/media3/exoplayer/SeekParameters;-><init>(JJ)V\n'
            '    invoke-interface {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer;->setSeekParameters(Landroidx/media3/exoplayer/SeekParameters;)V\n'
            '    int-to-long v3, v2\n'
            '    invoke-interface {v0, v3, v4}, Landroidx/media3/common/Player;->seekTo(J)V\n'
            '    sget-object v1, Landroidx/media3/exoplayer/SeekParameters;->EXACT:Landroidx/media3/exoplayer/SeekParameters;\n'
            '    invoke-interface {v0, v1}, Landroidx/media3/exoplayer/ExoPlayer;->setSeekParameters(Landroidx/media3/exoplayer/SeekParameters;)V',
        )],
    }
    for signature, replacements in changes.items():
        match = patch_profile.method(text, signature)
        body = match[0]
        for before, after in replacements:
            if body.count(before) != 1:
                raise patch_profile.Incompatible('TV seek changed: ' + signature)
            body = body.replace(before, after)
        text = text[:match.start()] + body + text[match.end():]
    player.write_text(text)


def build_variant(decoded, work, *, phone, badge_dex, subtitle_dex, tv_dex, build, java, env,
                  command, signing, expected_signer):
    label = 'phone' if phone else 'TV'
    print(f'Apply {label} theme and patches...', flush=True)
    patch_profile.apply_theme(decoded, patch_profile.DEFAULT, build, java, env, command, phone=phone)
    if not phone:
        patch_clean_artwork.patch_tree(decoded)
    patch_badges.patch_tree(decoded)
    tree = decoded / 'smali'
    if not phone:
        allow_grid_focus_zoom(tree)
        patch_tv_player(tree)
        if subtitle_dex is not None:
            patch_tv_seek(tree)

    print(f'Build and sign {label} APK...', flush=True)
    unsigned = work / 'unsigned.apk'
    aligned = work / 'aligned.apk'
    signed = work / 'signed.apk'
    run(command + ['b', '--aapt', build / 'aapt2', '-o', unsigned, decoded], env)
    helpers = [badge_dex] if phone else [tv_dex[0], badge_dex, *tv_dex[1:]]
    if subtitle_dex is not None:
        helpers.append(subtitle_dex)
    # Keep the helper DEX files outside the application's primary DEX, as in the individual patches.
    with zipfile.ZipFile(unsigned, 'a', compression=zipfile.ZIP_DEFLATED) as apk:
        if [name for name in apk.namelist() if re.fullmatch(r'classes\d*\.dex', name)] != ['classes.dex']:
            raise ValueError('Expected the reviewed single-DEX film.mov build')
        for number, helper in enumerate(helpers, start=2):
            apk.write(helper, f'classes{number}.dex')
    run([build / 'zipalign', '-P', '16', '-f', '4', unsigned, aligned], env)
    signer = build / 'apksigner'
    run([signer, 'sign', *signing, '--v4-signing-enabled', 'false', '--out', signed, aligned], env)
    if patch_clean_artwork.certificate(signer, signed, env) != expected_signer:
        raise ValueError('Output APK has an unexpected signing certificate')
    run([build / 'zipalign', '-c', '-P', '16', '4', signed], env)
    signed.chmod(0o600)
    return signed


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path, help='Official signed film.mov APK')
    parser.add_argument('--output', type=Path, required=True)
    variant = parser.add_mutually_exclusive_group()
    variant.add_argument('--phone', action='store_true', help='Build only the phone variant')
    variant.add_argument('--phone-output', type=Path, help='Build a phone APK alongside the TV APK')
    parser.add_argument('--favorites', action='store_true', help='Include sorting, comments and their sync for film.mov 4.2 and 5.0')
    parser.add_argument('--keystore', type=Path, required=True, help='Dedicated key for signing film.mov updates')
    parser.add_argument('--alias', required=True)
    parser.add_argument('--ks-pass-file', type=Path, required=True)
    args = parser.parse_args()
    source = args.apk.resolve()
    variants = [(args.phone, args.output.resolve())]
    if args.phone_output:
        variants.append((True, args.phone_output.resolve()))
    outputs = [output for _, output in variants]
    sidecars = [output.with_name(output.name + '.idsig') for output in outputs]
    if len({source, *outputs, *sidecars}) != 1 + 2 * len(outputs):
        parser.error('Input, outputs and signature sidecars must have separate paths')
    if {args.keystore.resolve(), args.ks_pass_file.resolve()} & set(outputs + sidecars):
        parser.error('Output must not overwrite signing credentials')

    build, java, env = patch_profile.tools()
    expected_signer = validate_film_key(args.keystore, args.alias, args.ks_pass_file)
    if patch_clean_artwork.certificate(build / 'apksigner', source, env) != patch_profile.UPSTREAM_CERT:
        raise patch_profile.Incompatible('Unrecognized upstream signer (or APK already re-signed)')
    version = film_version(build, source, env)
    if args.favorites and version == '4.1':
        parser.error('--favorites requires film.mov 4.2 or 5.0')
    signing = ['--ks', args.keystore.resolve(), '--ks-key-alias', args.alias,
               '--ks-pass', 'file:' + str(args.ks_pass_file.resolve())]
    command = patch_profile.apktool(java, env)
    android = build.parents[1] / 'platforms/android-35/android.jar'

    with ExitStack() as stack:
        for output in outputs:
            output.parent.mkdir(parents=True, exist_ok=True)
        work = Path(stack.enter_context(tempfile.TemporaryDirectory(
            prefix='film-personal-build-', dir=outputs[0].parent)))
        decoded = work / 'decoded'
        print('Decode official APK and apply common patches...', flush=True)
        run(command + ['d', '-b', '-o', decoded, source], env)
        patch_profile.prepare_profile(decoded)

        subtitle_dex = None
        film_tree = decoded / 'smali/mov/film'
        if version == '5.0':
            patch_rezka_start.patch_tree(film_tree)
            drawables = patch_subtitle_controls.drawable_ids(film_tree)
            patch_subtitle_controls.patch_tree(film_tree, drawables)
            subtitle_work = work / 'subtitles'
            subtitle_work.mkdir()
            subtitle_dex = patch_subtitle_controls.compile_adapter(subtitle_work, build, java, android, env, drawables)

        badge_work = work / 'badges'
        badge_work.mkdir()
        badge_dex = patch_badges.compile_adapter(badge_work, build, java, android, env)

        if args.favorites:
            subprocess.run([str(PROJECT / 'gradlew'), '-p', str(ROOT / 'updater'),
                            'runtimeJars', '--console=plain'], env=env, check=True)
            favorites_work = work / 'favorites'
            favorites_work.mkdir()

            def smali(tool, *params):
                run([java, '-Xmx1536m', '-cp', patch_favorites.RUNTIME / '*',
                     f'org.jf.{tool}.Main', *params], env)

            patch_favorites.patch_tree(decoded / 'smali', patch_favorites.compile_view(favorites_work, smali))

        tv_dex = []
        if not args.phone:
            tv_work = work / 'tv-helpers'
            tv_work.mkdir()
            media_work = tv_work / 'media'
            media_work.mkdir()
            tv_dex = [
                patch_clean_artwork.compile_adapter(tv_work, build, java, android, env),
                patch_media_session.compile_bridge(media_work, build, java, android),
                patch_video_lifecycle.compile_callback(tv_work, build, java, android),
            ]

        finished = []
        for index, (phone, output) in enumerate(variants):
            variant_work = Path(stack.enter_context(tempfile.TemporaryDirectory(
                prefix='film-variant-', dir=output.parent)))
            variant_tree = variant_work / 'decoded'
            if index < len(variants) - 1:
                shutil.copytree(decoded, variant_tree)
            else:
                # Keep the decoded tree on its original filesystem.
                variant_tree = decoded
            signed = build_variant(
                variant_tree, variant_work, phone=phone, badge_dex=badge_dex,
                subtitle_dex=subtitle_dex, tv_dex=tv_dex, build=build, java=java, env=env, command=command,
                signing=signing, expected_signer=expected_signer,
            )
            finished.append((signed, output))

        for signed, output in finished:
            signed.replace(output)
            output.with_name(output.name + '.idsig').unlink(missing_ok=True)
            print('Ready:', output)


if __name__ == '__main__':
    main()
