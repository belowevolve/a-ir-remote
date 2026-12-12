#!/usr/bin/env python3
"""Add sorting, grouping and personal comments to film.mov favorites on phone and TV."""

import argparse
import io
import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from add_updater import BUILD, JAVA, ROOT, SDK, hunks, normalized, run, validate_film_key
from patch_clean_artwork import signature_entry

PHONE = 'Lmov/film/PhoneActivity;'
TV = 'Lmov/film/MainActivity;'
VIEW = 'Lmov/film/FavoriteView;'
PHONE_PATH = 'mov/film/PhoneActivity.smali'
TV_PATH = 'mov/film/MainActivity.smali'
BACKUP_PATH = 'mov/film/Backup.smali'
SYNC_PATH = 'mov/film/Sync.smali'
LINK_PATH = 'mov/film/SyncLink.smali'
LAN_SYNC_PATH = 'mov/film/SyncLink$16.smali'
ADAPTER_PREFIX = 'mov/film/FavoriteView'
RECIPE = 'assets/airupdate/recipe.zip'
RUNTIME = ROOT / 'updater/build/runtime'

# Compile against the existing app API. Only FavoriteView classes enter the APK.
UPSTREAM_API = '''
package mov.film;
import android.app.Activity;
import android.content.Context;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.List;
import org.json.JSONObject;

class PhoneActivity extends Activity {
    void refreshFavoriteView(boolean scrollToTop) {}
    View favoriteNoteTile(Film film, int width) { return null; }
}
class MainActivity extends Activity {
    List<Film> favoriteFilms() { return null; }
    void openFavoriteCard(Film film) {}
}
class Film {
    String title, link, rating, source;
    String year() { return null; }
}
interface Source { Details details(String link); }
class Sources { static Source byId(String id) { return null; } }
class Details { String genres; }
class Lang { static String t(String value) { return null; } }
class ImageLoader { static void load(ImageView view, String url) {} }
class Posters { static String best(Film film) { return null; } }
class SyncCloud { static void changed(Context context) {} }
class SyncLink {
    interface Told {}
    static class Peer { Peer(String id, String name, String host, int port, String kind) {} }
    static class Device {
        String id, model, kind;
        boolean self;
    }
    static void kick(Context context, boolean force, Told callback) {}
    static JSONObject mateHosts(Context context) { return null; }
    static List<Device> devices(Context context) { return null; }
}
class Type {
    static void key(TextView view) {}
    static void note(TextView view) {}
    static void noteKey(TextView view) {}
}
'''


def hook(text, name, before, after, deltas=None):
    pattern = r'(?ms)^\.method [^\n]* ' + re.escape(name) + r'\n.*?^\.end method'
    match = re.search(pattern, text)
    if match is not None and isinstance(before, re.Pattern):
        anchor = before.search(match[0])
        if anchor is not None:
            before = anchor[0]
            after = before + after
    if match is None or not isinstance(before, str) or match[0].count(before) != 1:
        raise ValueError('Unsupported layout in ' + name)
    if deltas is not None:
        deltas.append({'before': normalized(before), 'after': normalized(after)})
    return text[:match.start()] + match[0].replace(before, after) + text[match.end():]


def patch_phone(original):
    field = f'{PHONE}->airFavoriteView:{VIEW}'
    text = original.replace('.field ', f'.field private airFavoriteView:{VIEW}\n\n.field ', 1)
    # Attach to the list header without reusing registers from buildList.
    attach = re.compile(
        rf'    iget-object v0, p0, {PHONE}->(?:listPane|listTop):Landroid/widget/LinearLayout;\s+'
        rf'iget-object (?P<head>v\d+), p0, {PHONE}->listHead:Landroid/widget/LinearLayout;\s+'
        r'invoke-virtual \{v0, (?P=head)\}, Landroid/view/ViewGroup;->addView\(Landroid/view/View;\)V'
    )
    text = hook(text, 'buildList()Landroid/view/View;', attach,
                f'\n    invoke-direct {{p0}}, {PHONE}->airAttachFavoriteView()V')

    mark = f'    invoke-direct {{p0}}, {PHONE}->markKeepTabs()V'
    text = hook(text, 'markTabs()V', mark, mark + f'''
    iget-object v0, p0, {field}
    iget v3, p0, {PHONE}->tab:I
    iget v4, p0, {PHONE}->keepAll:I
    invoke-virtual {{v0, v3, v4}}, {VIEW}->setTab(II)V''')

    text = hook(text, 'fromKeep()Ljava/util/List;', '    return-object v0', f'''
    iget-object v1, p0, {field}
    invoke-virtual {{v1, v0}}, {VIEW}->arrange(Ljava/util/List;)Ljava/util/List;
    move-result-object v0
    return-object v0''')

    place = re.compile(r'^    if-ge p1, p2, :cond_\w+$', re.M)
    text = hook(text, 'placeTiles(II)V', place, f'''
    iget v0, p0, {PHONE}->tab:I
    const/4 v1, 0x4
    if-ne v0, v1, :air_tile
    iget-object v0, p0, {field}
    iget-object v1, p0, {PHONE}->gridBox:Landroid/widget/LinearLayout;
    invoke-virtual {{v0, v1, p1}}, {VIEW}->renderHeader(Landroid/widget/LinearLayout;I)V
    :air_tile''')

    return text + f'''
.method private airAttachFavoriteView()V
    .locals 3
    invoke-direct {{p0}}, {PHONE}->sourceChip()Landroid/widget/TextView;
    move-result-object v0
    new-instance v1, {VIEW}
    invoke-direct {{v1, p0, v0}}, {VIEW}-><init>({PHONE}Landroid/widget/TextView;)V
    iput-object v1, p0, {field}
    iget-object v2, p0, {PHONE}->listHead:Landroid/widget/LinearLayout;
    invoke-virtual {{v2, v0}}, Landroid/view/ViewGroup;->addView(Landroid/view/View;)V
    return-void
.end method

.method final refreshFavoriteView(Z)V
    .locals 2
    iget v0, p0, {PHONE}->tab:I
    const/4 v1, 0x4
    if-ne v0, v1, :done
    invoke-direct {{p0}}, {PHONE}->showShelf()V
    if-eqz p1, :done
    iget-object v0, p0, {PHONE}->gridScroll:Landroid/widget/ScrollView;
    const/4 v1, 0x0
    invoke-virtual {{v0, v1, v1}}, Landroid/view/View;->scrollTo(II)V
    :done
    return-void
.end method
'''


def patch_notes_phone(text, deltas=None):
    if f'{VIEW}->renderRow(' in text:
        return text
    if 'airFavoriteView:' not in text:
        text = patch_phone(text)

    film = 'Lmov/film/Film;'
    layout = 'Landroid/widget/LinearLayout;'
    field = f'{PHONE}->airFavoriteView:{VIEW}'
    header = f'    invoke-virtual {{v0, v1, p1}}, {VIEW}->renderHeader({layout}I)V'
    loop = re.search(r'(?m)^    (:\w+)\n\s+if-ge p1, p2, :\w+$', text)
    if loop is None:
        raise ValueError('Unsupported favorites grid loop')
    text = hook(text, 'placeTiles(II)V', header, header + f'''
    iget-object v2, p0, {PHONE}->films:Ljava/util/List;
    invoke-interface {{v2, p1}}, Ljava/util/List;->get(I)Ljava/lang/Object;
    move-result-object v2
    check-cast v2, {film}
    invoke-virtual {{v0, v1, v2}}, {VIEW}->renderRow({layout}{film})Z
    move-result v2
    if-eqz v2, :air_note_grid
    add-int/lit8 p1, p1, 0x1
    goto {loop[1]}
    :air_note_grid''', deltas)

    tile = f'    invoke-direct {{p0, v2, v1, v3}}, {PHONE}->tile({film}ZI)Landroid/view/View;'
    tile += '\n\n    move-result-object v1'
    text = hook(text, 'placeTiles(II)V', tile, tile + f'''
    const/4 v4, 0x4
    iget v3, p0, {PHONE}->tab:I
    if-ne v3, v4, :air_note_done
    iget-object v3, p0, {field}
    check-cast v1, {layout}
    invoke-virtual {{v3, v1, v2}}, {VIEW}->addTileNote({layout}{film})V
    :air_note_done''', deltas)

    refresh = '.method final refreshFavoriteView(Z)V\n'
    bridge = f'''
.method final favoriteNoteTile({film}I)Landroid/view/View;
    .locals 1
    const/4 v0, 0x0
    invoke-direct {{p0, p1, v0, p2}}, {PHONE}->tile({film}ZI)Landroid/view/View;
    move-result-object v0
    return-object v0
.end method
'''
    if text.count(refresh) != 1:
        raise ValueError('Missing favorites refresh method')
    if deltas is not None:
        deltas.append({'before': refresh, 'after': normalized(bridge) + refresh})
    return text.replace(refresh, bridge + '\n' + refresh)


def patch_backup(text):
    if f'{VIEW}->backupSettings(' in text:
        return text
    anchor = '    sput-object v0, Lmov/film/Backup;->SETTINGS:[Ljava/lang/String;'
    return hook(text, '<clinit>()V', anchor, f'''
    invoke-static {{v0}}, {VIEW}->backupSettings([Ljava/lang/String;)[Ljava/lang/String;
    move-result-object v0
{anchor}''')


def patch_tv(text):
    adapter = 'Lmov/film/FavoriteViewTv;'
    if f'{adapter}->attach(' in text:
        return text
    anchor = (
        f'    iput-object v0, p0, {TV}->keepNew:Landroid/widget/TextView;\n\n'
        f'    iget-object v3, p0, {TV}->keepTabs:Lmov/film/MainActivity$Lane;\n\n'
        '    invoke-virtual {v3, v0}, Landroid/view/ViewGroup;->addView(Landroid/view/View;)V'
    )
    text = hook(text, 'markKeepTabs()V', anchor, anchor + f'''
    invoke-direct {{p0}}, {TV}->keepNewChip()Landroid/widget/TextView;
    move-result-object v0
    invoke-static {{p0, v3, v0}}, {adapter}->attach({TV}Landroid/widget/LinearLayout;Landroid/widget/TextView;)V''')
    return text + f'''
.method final favoriteFilms()Ljava/util/List;
    .locals 1
    invoke-direct {{p0}}, {TV}->fromKeep()Ljava/util/List;
    move-result-object v0
    return-object v0
.end method

.method final openFavoriteCard(Lmov/film/Film;)V
    .locals 0
    invoke-direct {{p0, p1}}, {TV}->openCard(Lmov/film/Film;)V
    return-void
.end method
'''


def patch_sync(text):
    adapter = 'Lmov/film/FavoriteViewNotes;'
    if f'{adapter}->snapshot(' in text:
        return text
    proto = '(Landroid/content/Context;Lorg/json/JSONObject;)'
    stores = '    const-string p0, "stores"'
    text = hook(text, 'snapshot(Landroid/content/Context;)Lorg/json/JSONObject;', stores, f'''
    invoke-static {{p0, v1}}, {adapter}->snapshot{proto}V
{stores}''')
    total = '    add-int v16, v1, v13'
    return hook(text, 'merge' + proto + 'I', total, total + f'''
    invoke-static {{v0, v4}}, {adapter}->merge{proto}I
    move-result v6
    add-int v16, v16, v6''')


def patch_link(text):
    method = 'mateHosts(Landroid/content/Context;)Lorg/json/JSONObject;'
    before = '.method private static ' + method
    after = '.method static ' + method
    if text.count(before) == 1:
        return text.replace(before, after)
    if text.count(after) == 1:
        return text
    raise ValueError('Unsupported sync peer address store')


def patch_lan_sync(text):
    adapter = 'Lmov/film/FavoriteViewNotes;'
    if f'{adapter}->syncPeers(' in text:
        return text
    anchor = '    invoke-interface {v2}, Ljava/util/List;->isEmpty()Z'
    return hook(text, 'run()V', anchor, f'''
    iget-object v4, p0, Lmov/film/SyncLink$16;->val$app:Landroid/content/Context;
    invoke-static {{v4, v2}}, {adapter}->syncPeers(Landroid/content/Context;Ljava/util/List;)Ljava/util/List;
    move-result-object v2
{anchor}''')


def compile_view(work, smali):
    api = work / 'Upstream.java'
    api.write_text(UPSTREAM_API)
    classes = work / 'classes'
    android = SDK / 'platforms/android-35/android.jar'
    adapters = sorted(ROOT.glob('FavoriteView*.java'))
    run([JAVA / 'javac', '--release', '8', '-cp', android, '-d', classes, api, *adapters])
    dex = work / 'adapter'
    dex.mkdir()
    run([BUILD / 'd8', '--min-api', '28', '--lib', android, '--classpath', classes,
         '--output', dex, *sorted((classes / 'mov/film').glob('FavoriteView*.class'))])
    tree = work / 'adapter-smali'
    smali('baksmali', 'disassemble', '--api', '28', '--debug-info', 'false', '-o', tree, dex / 'classes.dex')
    return {file.relative_to(tree).as_posix(): file.read_text() for file in tree.rglob('*.smali')}


def update_recipe(data, changes, additions):
    result = io.BytesIO()
    with zipfile.ZipFile(io.BytesIO(data)) as old, zipfile.ZipFile(result, 'w', zipfile.ZIP_DEFLATED) as new:
        config = json.loads(old.read('recipe.json'))
        config['code'] = [item for item in config['code'] if not item['path'].startswith(ADAPTER_PREFIX)]
        for path, delta in changes.items():
            entry = next((item for item in config['code'] if item['path'] == path), None)
            if entry is None:
                entry = {'path': path, 'hunks': []}
                config['code'].append(entry)
            entry['hunks'].extend(delta)
        for path, code in additions.items():
            name = 'added/' + path
            new.writestr(name, normalized(code))
            config['code'].append({'path': path, 'added': name})
        for item in old.infolist():
            if item.filename != 'recipe.json' and not item.filename.startswith('added/' + ADAPTER_PREFIX):
                new.writestr(item, old.read(item))
        new.writestr('recipe.json', json.dumps(config, ensure_ascii=False))
    return result.getvalue()


def patch_tree(tree, added, *, record_recipe=False):
    changes = {}
    # Both interfaces are selectable at runtime and share the same adapter classes.
    patches = ((PHONE_PATH, patch_notes_phone), (TV_PATH, patch_tv), (BACKUP_PATH, patch_backup),
               (SYNC_PATH, patch_sync), (LINK_PATH, patch_link), (LAN_SYNC_PATH, patch_lan_sync))
    for path, patch in patches:
        file = tree / path
        original = file.read_text()
        deltas = [] if record_recipe and path == PHONE_PATH and 'airFavoriteView:' in original else None
        updated = patch(original, deltas) if path == PHONE_PATH else patch(original)
        if updated != original:
            if record_recipe:
                changes[path] = deltas if deltas is not None else hunks(normalized(original), normalized(updated))
            file.write_text(updated)
    for path in tree.glob(ADAPTER_PREFIX + '*.smali'):
        path.unlink()
    for path, code in added.items():
        (tree / path).write_text(code)
    return changes


def signer(apk):
    output = subprocess.check_output([BUILD / 'apksigner', 'verify', '--print-certs', apk], text=True)
    return re.findall(r'^Signer #\d+ certificate SHA-256 digest: (\w+)$', output, re.M)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('apk', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--keystore', type=Path, required=True)
    parser.add_argument('--alias', required=True)
    parser.add_argument('--ks-pass-file', type=Path, required=True)
    args = parser.parse_args()
    if args.apk.resolve() == args.output.resolve():
        raise ValueError('Separate output required')
    validate_film_key(args.keystore, args.alias, args.ks_pass_file)
    original_signers = signer(args.apk)
    if len(original_signers) != 1:
        raise ValueError('Expected one signer on the original APK')

    def smali(tool, *params):
        run([JAVA / 'java', '-Xmx1536m', '-cp', RUNTIME / '*', f'org.jf.{tool}.Main', *params])

    with tempfile.TemporaryDirectory(prefix='film-favorites-') as temporary:
        work = Path(temporary)
        core = work / 'core.dex'
        tree = work / 'core'
        with zipfile.ZipFile(args.apk) as source:
            core.write_bytes(source.read('classes.dex'))
            smali('baksmali', 'disassemble', '--api', '28', '--debug-info', 'false', '-o', tree, core)
            added = compile_view(work, smali)
            changes = patch_tree(tree, added, record_recipe=RECIPE in source.namelist())
            smali('smali', 'assemble', '--api', '28', '-o', core, tree)

            recipe = None
            if RECIPE in source.namelist():
                recipe = update_recipe(source.read(RECIPE), changes, added)
            unsigned = work / 'unsigned.apk'
            with zipfile.ZipFile(unsigned, 'w', zipfile.ZIP_DEFLATED) as target:
                for item in source.infolist():
                    name = item.filename
                    if signature_entry(name):
                        continue
                    if name == 'classes.dex':
                        data = core.read_bytes()
                    elif name == RECIPE and recipe is not None:
                        data = recipe
                    else:
                        data = source.read(item)
                    target.writestr(item, data)

        aligned = work / 'aligned.apk'
        signed = work / 'signed.apk'
        run([BUILD / 'zipalign', '-P', '16', '-f', '4', unsigned, aligned])
        run([BUILD / 'apksigner', 'sign', '--ks', args.keystore, '--ks-key-alias', args.alias,
             '--ks-pass', 'file:' + str(args.ks_pass_file), '--v4-signing-enabled', 'false', '--out', signed, aligned])
        if signer(signed) != original_signers:
            raise ValueError('Signing key differs from the original APK')
        run([BUILD / 'zipalign', '-c', '-P', '16', '4', signed])
        args.output.parent.mkdir(parents=True, exist_ok=True)
        fd = os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, 'wb') as output:
            output.write(signed.read_bytes())


if __name__ == '__main__':
    main()
