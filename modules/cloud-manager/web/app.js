const icons = {
    cloud: '<path d="M7 18a4 4 0 0 1-.7-7.9 6 6 0 0 1 11.5.9 3.5 3.5 0 0 1-.3 7H7Z"/>',
    books: '<path d="M4 5.5c3-1 5.7-.5 8 1 2.3-1.5 5-2 8-1v12c-3-1-5.7-.5-8 1-2.3-1.5-5-2-8-1zM12 6.5v12"/>',
    image: '<rect x="3.5" y="4" width="17" height="16" rx="2"/><circle cx="9" cy="9" r="1.5"/><path d="m4 17 4-4 3 3 4-5 5 5"/>',
    fonts: '<path d="m4 18 5-12 5 12M6 14h6m3 4 3-7 3 7m-5-2h4"/>',
    folder: '<path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"/>',
    file: '<path d="M7 3.5h7l4.5 4.5v10.5a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2ZM14 4v4h4M8.5 12h6m-6 4h5"/>',
    trash: '<path d="M4 7h16M9 7V4.5h6V7m3 0-1 13H7L6 7m4 4v5m4-5v5"/>',
    refresh: '<path d="M20 10a8 8 0 1 0-.8 6M20 4v6h-6"/>',
    upload: '<path d="M12 16V4m-4 4 4-4 4 4M4 15v4a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4"/>',
    download: '<path d="M12 4v12m-4-4 4 4 4-4M4 16v3a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-3"/>',
    search: '<circle cx="10.5" cy="10.5" r="5.5"/><path d="m15 15 4 4"/>',
    more: '<circle cx="5" cy="12" r="1"/><circle cx="12" cy="12" r="1"/><circle cx="19" cy="12" r="1"/>',
    close: '<path d="m6 6 12 12M18 6 6 18"/>',
    right: '<path d="m9 6 6 6-6 6"/>',
};

const problems = {
    unauthorized: '登录令牌错误或已过期。',
    forbidden: '请从管理页的原地址登录。',
    invalid_path: '路径无效。请填写库内的相对路径。',
    destination_exists: '目标位置已存在同名文件或目录。',
    object_changed: '文件已被修改。请刷新列表后再试。',
    condition_required: '缺少文件版本信息。请刷新列表后再试。',
    not_found: '文件或目录已不存在。',
    copy_kept: '副本已写入，源文件的处理结果未确认。请刷新并检查两个位置。',
    file_too_large: '上传文件上限为 256 MiB。',
    copy_too_large: '当前只能移动 5 GiB 以内的文件。',
    folder_too_large: '单次目录操作上限为 1000 个文件。',
    upload_incomplete: '上传中断，请重试。',
    storage_error: '云存储操作失败。请检查服务端日志和该目录的权限。',
    too_many_requests: '尝试过于频繁，请 1 分钟后再试。',
};

const byId = id => document.getElementById(id);
const loginForm = byId('sign-in-form');
const dialog = byId('file-dialog');
const dialogForm = byId('dialog-form');
const uploadInput = byId('upload-input');
const search = byId('search');
const selectAll = byId('select-all');
const state = {
    libraries: [],
    library: null,
    folder: '',
    trash: false,
    serverQuery: '',
    gridView: false,
    entries: [],
    selected: new Map(),
    cursor: '',
    loading: false,
    writing: false,
};
let loadSequence = 0;

function element(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text != null) node.textContent = text;
    return node;
}

function setIcon(node, name) {
    node.innerHTML = '<svg aria-hidden="true" class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round">' + icons[name] + '</svg>';
}

function icon(name, className) {
    const node = element('span', className);
    setIcon(node, name);
    return node;
}

function button(label, className, action) {
    const node = element('button', className, label);
    node.type = 'button';
    if (action) node.addEventListener('click', action);
    return node;
}

function libraryIcon(kind) {
    return ({ books: 'books', images: 'image', fonts: 'fonts', files: 'folder' })[kind] || 'folder';
}

function entryKey(entry) {
    return entry.trashId || (entry.directory ? 'folder:' : 'file:') + entry.path;
}

function isImageName(name) {
    return /\.(jpe?g|png|webp|gif|bmp)$/i.test(name);
}

function isFontName(name) {
    return /\.(ttf|otf|woff2?)$/i.test(name);
}

function status(message = '', error = false) {
    const node = byId('status');
    node.textContent = message;
    node.classList.toggle('error', error);
}

function signIn(message = '') {
    if (dialog.open) dialog.close();
    loadSequence++;
    state.loading = false;
    state.entries = [];
    state.selected.clear();
    state.library = null;
    byId('workspace').hidden = true;
    byId('logout').hidden = true;
    byId('sign-in').hidden = false;
    byId('sign-in-error').hidden = !message;
    byId('sign-in-error').textContent = message;
}

function objectURL(suffix, params = {}) {
    const filtered = Object.entries(params).filter(([, v]) => v !== '' && v != null);
    const query = new URLSearchParams(filtered).toString();
    return '/api/v1/libraries/' + encodeURIComponent(state.library.id) + '/' + suffix + (query ? '?' + query : '');
}

async function request(url, options) {
    const response = await fetch(url, options);
    if (response.ok) return response.status === 204 ? null : response.json();
    const problem = await response.json().catch(() => ({}));
    const code = problem.error;
    const message = problems[code] || '请求失败（' + response.status + '）。';
    if (response.status === 401 && state.library) signIn(message);
    throw new Error(message);
}

async function openWorkspace() {
    const libraries = await request('/api/v1/libraries');
    state.libraries = libraries;
    byId('workspace').hidden = false;
    byId('logout').hidden = false;
    byId('sign-in').hidden = true;
    select(libraries[0], '', false);
}

function select(library, folder = '', trash = false) {
    if (state.writing || !library) return;
    state.library = library;
    state.folder = folder;
    state.trash = trash;
    state.serverQuery = '';
    state.entries = [];
    state.selected.clear();
    state.cursor = '';
    if (library.kind !== 'images' || trash) state.gridView = false;
    search.value = '';
    status();
    renderNavigation();
    void load();
}

function renderNavigation() {
    const nav = byId('libraries');
    nav.replaceChildren();
    for (const library of state.libraries) {
        const item = button('', 'rail-item', () => select(library));
        item.append(icon(libraryIcon(library.kind)), element('span', '', library.name));
        if (!state.trash && library.id === state.library.id) item.setAttribute('aria-current', 'page');
        nav.append(item);
    }
    const trash = byId('trash');
    byId('trash-label').textContent = state.library ? state.library.name + ' · 回收站' : '回收站';
    if (state.trash) trash.setAttribute('aria-current', 'page');
    else trash.removeAttribute('aria-current');

    const library = state.library;
    const folder = state.folder;
    const parts = state.trash ? ['回收站'] : folder.split('/').filter(Boolean);
    const crumbs = byId('breadcrumbs');
    crumbs.replaceChildren();
    if (parts.length) {
        crumbs.append(button(library.name, 'crumb quiet', () => select(library)));
    }
    for (const [index, part] of parts.entries()) {
        crumbs.append(icon('right'));
        if (index === parts.length - 1) {
            const here = element('span', 'crumb-current', part);
            here.setAttribute('aria-current', 'location');
            crumbs.append(here);
        } else {
            const prefix = parts.slice(0, index + 1).join('/');
            crumbs.append(button(part, 'crumb quiet', () => select(library, prefix)));
        }
    }
    if (!parts.length) crumbs.append(element('span', 'crumb-current', '云端目录'));
    byId('location').textContent = state.trash ? library.name + ' · 回收站' : (parts.at(-1) || library.name);
    byId('date-heading').textContent = state.trash ? '移入时间' : '修改时间';
    byId('upload').hidden = state.trash;
    byId('mkdir').hidden = state.trash;
    const canGrid = !state.trash && library.kind === 'images';
    const viewToggle = byId('view-toggle');
    viewToggle.hidden = !canGrid;
    viewToggle.textContent = state.gridView ? '列表视图' : '网格视图';
}

function setControls() {
    const disabled = state.writing || state.loading;
    for (const id of ['refresh', 'upload', 'mkdir', 'more', 'empty-trash', 'view-toggle']) {
        const node = byId(id);
        if (node) node.disabled = disabled;
    }
    byId('logout').disabled = state.writing;
    byId('empty-trash').hidden = !state.trash || state.entries.length === 0;
}

async function load(append = false, preserveStatus = false) {
    const sequence = ++loadSequence;
    const params = {
        prefix: state.folder,
        cursor: append ? state.cursor : '',
    };
    if (!state.trash && state.serverQuery) params.q = state.serverQuery;
    const url = objectURL(state.trash ? 'trash' : 'objects', params);
    if (!preserveStatus) status();
    if (!append) state.selected.clear();
    state.loading = true;
    renderRows();
    try {
        const result = await request(url);
        if (sequence !== loadSequence) return;
        const all = append ? [...state.entries, ...result.entries] : result.entries;
        const unique = new Map(all.map(entry => [entryKey(entry), entry]));
        state.entries = [...unique.values()].sort((a, b) => {
            const order = state.trash ? b.modified - a.modified : Number(b.directory) - Number(a.directory);
            return order || a.path.localeCompare(b.path, 'zh-CN', { numeric: true });
        });
        state.cursor = result.cursor || '';
    } catch (error) {
        if (sequence === loadSequence) status(error.message, true);
    } finally {
        if (sequence === loadSequence) {
            state.loading = false;
            renderRows();
        }
    }
}

const dateFormat = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'medium', timeStyle: 'short' });

function fileSize(size) {
    if (size < 1024) return size + ' B';
    if (size < 1048576) return (size / 1024).toFixed(1) + ' KiB';
    if (size < 1073741824) return (size / 1048576).toFixed(1) + ' MiB';
    return (size / 1073741824).toFixed(1) + ' GiB';
}

function entryName(entry) {
    return entry.path.split('/').at(-1);
}

function renderBatchBar() {
    const bar = byId('batch-bar');
    const selected = [...state.selected.values()];
    bar.hidden = selected.length === 0;
    if (!selected.length) return;
    byId('batch-count').textContent = '已选 ' + selected.length + ' 项';
    const actions = byId('batch-actions');
    actions.replaceChildren();
    if (state.trash) {
        actions.append(
            button('批量恢复', 'primary', () => runBatch('restore', selected)),
            button('批量永久删除', 'danger', () => confirm('批量永久删除',
                '确认永久删除已选的 ' + selected.length + ' 项？删除后无法恢复。', '永久删除',
                () => runBatch('purge', selected))),
        );
    } else {
        actions.append(
            button('批量移动', 'secondary', () => promptBatchMove(selected)),
            button('批量移入回收站', 'danger', () => confirm('批量移入回收站',
                '将已选的 ' + selected.length + ' 项移入回收站？', '移入回收站',
                () => runBatch('trash', selected))),
        );
    }
    actions.append(button('取消选择', 'quiet', () => { state.selected.clear(); renderRows(); }));
}

function renderRows() {
    const query = search.value.trim().toLocaleLowerCase();
    const entries = state.serverQuery
        ? state.entries
        : state.entries.filter(entry => entry.path.toLocaleLowerCase().includes(query));

    const table = byId('file-table');
    const grid = byId('thumb-grid');
    const showGrid = state.gridView && !state.trash && state.library?.kind === 'images';
    table.hidden = showGrid;
    grid.hidden = !showGrid;

    if (showGrid) {
        grid.replaceChildren();
        for (const entry of entries) {
            const name = entryName(entry);
            const card = element('div', 'thumb-card' + (state.selected.has(entryKey(entry)) ? ' selected' : ''));
            const open = () => entry.directory ? select(state.library, entry.path) : showEntry(entry);
            const checkbox = element('input', 'thumb-check');
            checkbox.type = 'checkbox';
            checkbox.checked = state.selected.has(entryKey(entry));
            checkbox.addEventListener('change', () => {
                if (checkbox.checked) state.selected.set(entryKey(entry), entry);
                else state.selected.delete(entryKey(entry));
                renderBatchBar();
                card.classList.toggle('selected', checkbox.checked);
            });
            card.append(checkbox);
            const previewBox = element('button', 'thumb-box');
            previewBox.type = 'button';
            previewBox.addEventListener('click', open);
            if (entry.directory) {
                previewBox.append(icon('folder', 'entry-icon folder'));
            } else if (isImageName(name) && entry.size <= 24 * 1048576) {
                const img = element('img', 'thumb-img');
                img.loading = 'lazy';
                img.alt = name;
                img.src = objectURL('file', { path: entry.path, preview: '1' });
                previewBox.append(img);
            } else {
                previewBox.append(icon('file', 'entry-icon'));
            }
            const label = element('span', 'thumb-name', name);
            label.title = entry.path;
            card.append(previewBox, label);
            grid.append(card);
        }
    } else {
        const rows = byId('file-rows');
        rows.replaceChildren();
        for (const entry of entries) {
            const key = entryKey(entry);
            const name = state.trash || state.serverQuery ? entry.path : entryName(entry);
            const row = element('tr');
            const checkCell = element('td');
            const box = element('input');
            box.type = 'checkbox';
            box.checked = state.selected.has(key);
            box.disabled = state.writing;
            box.setAttribute('aria-label', '选择 ' + name);
            box.addEventListener('change', () => {
                if (box.checked) state.selected.set(key, entry);
                else state.selected.delete(key);
                renderBatchBar();
            });
            checkCell.append(box);
            row.append(checkCell);

            const nameCell = element('td');
            const open = () => entry.directory ? select(state.library, entry.path) : showEntry(entry);
            const control = button('', 'entry', open);
            const type = entry.directory ? 'folder' : libraryIcon(state.library.kind);
            control.append(icon(type, 'entry-icon ' + type), element('span', 'name', name));
            control.title = name;
            control.disabled = state.writing;
            nameCell.append(control);
            row.append(nameCell, element('td', 'size', entry.directory ? '—' : fileSize(entry.size)));
            row.append(element('td', 'date', entry.modified ? dateFormat.format(entry.modified) : '—'));

            const actionCell = element('td');
            const actions = button('', 'quiet icon-button', () => entry.directory ? showFolderMenu(entry) : showEntry(entry));
            actions.append(icon('more'));
            actions.setAttribute('aria-label', '操作 ' + name);
            actions.disabled = state.writing;
            actionCell.append(actions);
            row.append(actionCell);
            rows.append(row);
        }
        selectAll.checked = entries.length > 0 && entries.every(entry => state.selected.has(entryKey(entry)));
        selectAll.disabled = state.writing || entries.length === 0;
    }

    const empty = byId('empty');
    empty.hidden = entries.length > 0;
    empty.textContent = state.loading ? '正在加载…' :
        state.serverQuery ? '全库搜索没有匹配「' + state.serverQuery + '」的文件。' :
            query ? '当前列表无匹配项，按回车可检索整个库。' :
                state.trash ? '此库的回收站为空。' : '此目录暂无文件，可点击上传或直接拖拽文件到此处。';
    byId('file-count').textContent = state.loading && !entries.length ? '' :
        (state.serverQuery ? '搜索结果 ' : '') + entries.length + ' 项' + (state.cursor ? '（已加载）' : '');
    byId('more-slot').hidden = !state.cursor;
    renderBatchBar();
    setControls();
}

function showDialog(title, body, actions, submit) {
    byId('dialog-title').textContent = title;
    byId('dialog-body').replaceChildren(...body);
    byId('dialog-actions').replaceChildren(...actions);
    dialogForm.onsubmit = event => {
        event.preventDefault();
        submit?.();
    };
    if (!dialog.open) dialog.showModal();
}

function showFolderMenu(entry) {
    if (state.writing) return;
    const name = entryName(entry);
    showDialog('目录 · ' + name, [element('p', 'detail-path', entry.path)], [
        button('打开目录', 'secondary', () => { dialog.close(); select(state.library, entry.path); }),
        button('重命名或移动目录', 'secondary', () => promptMove(entry)),
        button('移入回收站', 'danger', () => confirm('目录移入回收站',
            '将目录「' + name + '」内的全部文件移入回收站？', '移入回收站',
            () => mutate('trash', entry, '目录已移入回收站。'))),
    ]);
}

function showEntry(entry) {
    if (state.writing) return;
    const name = entryName(entry);
    const info = [element('p', 'detail-path', entry.path), element('p', 'detail-path', fileSize(entry.size))];
    if (state.trash) {
        showDialog(name, info, [
            button('永久删除', 'danger', () => confirm('永久删除', '删除后无法从回收站恢复「' + name + '」。', '永久删除',
                () => mutate('purge', entry, '已永久删除。'))),
            button('恢复到原位置', 'primary', () => mutate('restore', entry, '已恢复到原位置。')),
        ]);
        return;
    }
    if (isImageName(name) && entry.size <= 24 * 1048576) {
        const image = element('img', 'detail-preview');
        image.alt = name;
        image.addEventListener('error', () => image.replaceWith(element('p', 'detail-path', '图片预览不可用。')));
        image.src = objectURL('file', { path: entry.path, preview: '1' });
        info.unshift(image);
    } else if (isFontName(name) && entry.size <= 24 * 1048576 && typeof FontFace === 'function') {
        const specimen = element('div', 'font-specimen', '正在加载字体样例…');
        const family = 'legado-preview-' + Date.now();
        const url = objectURL('file', { path: entry.path, preview: 'font' });
        const face = new FontFace(family, 'url("' + url + '")');
        face.load().then(loaded => {
            document.fonts.add(loaded);
            specimen.style.fontFamily = '"' + family + '", serif';
            specimen.innerHTML = '<div>清风不识字，何故乱翻书。</div><div>The quick brown fox jumps over 0123456789.</div>';
        }).catch(() => {
            specimen.textContent = '字体样例加载失败。';
        });
        info.unshift(specimen);
    }
    const download = element('a', 'button-link secondary', '下载');
    download.prepend(icon('download'));
    download.href = objectURL('file', { path: entry.path });
    download.setAttribute('download', name);
    const actions = [download];
    if (entry.etag) {
        actions.push(
            button('改名或移动', 'secondary', () => promptMove(entry)),
            button('替换', 'secondary', () => promptReplace(entry)),
            button('移入回收站', 'danger', () => confirm('移入回收站', '将「' + name + '」移入回收站？', '移入回收站',
                () => mutate('trash', entry, '已移入回收站。'))),
        );
    }
    showDialog(name, info, actions);
}

function submitButton(label, className = 'primary') {
    const control = button(label, className);
    control.type = 'submit';
    return control;
}

function cancelButton(back) {
    return button('取消', 'quiet', back || (() => dialog.close()));
}

function confirm(title, message, label, action) {
    showDialog(title, [element('p', '', message)], [cancelButton(), submitButton(label, 'danger')], action);
}

function promptMkdir() {
    const field = element('input');
    field.id = 'new-folder';
    field.required = true;
    field.placeholder = '例如 玄幻/长篇';
    const label = element('label', '', '目录名称');
    label.htmlFor = field.id;
    showDialog('新建目录', [label, field, element('p', 'detail-path', '将在当前位置下创建目录（支持多级路径）。')],
        [cancelButton(), submitButton('创建')], () => {
            const name = field.value.trim().replace(/^\/+|\/+$/g, '');
            if (!name) return;
            const path = (state.folder ? state.folder + '/' : '') + name;
            void write('目录已创建。', () => request(objectURL('mkdir'), {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ path }),
            }));
        });
    field.focus();
}

function promptMove(entry) {
    const field = element('input');
    field.id = 'destination';
    field.value = entry.path;
    field.required = true;
    field.spellcheck = false;
    const label = element('label', '', '目标路径');
    label.htmlFor = field.id;
    showDialog(entry.directory ? '移动或重命名目录' : '改名或移动',
        [label, field, element('p', 'detail-path', '路径从当前库的根目录算起。')],
        [cancelButton(() => entry.directory ? showFolderMenu(entry) : showEntry(entry)), submitButton('保存')], () => {
            if (field.value === entry.path) {
                dialog.close();
                return;
            }
            void mutate('move', entry, '已保存新路径。', { destination: field.value });
        });
    field.focus();
    field.setSelectionRange(field.value.lastIndexOf('/') + 1, field.value.length);
}

function promptBatchMove(entries) {
    const field = element('input');
    field.id = 'batch-dest';
    field.value = state.folder;
    field.placeholder = '留空表示移至库根目录，或填 目标子目录';
    const label = element('label', '', '目标目录');
    label.htmlFor = field.id;
    showDialog('批量移动到目录', [label, field], [cancelButton(), submitButton('移动')], () => {
        const prefix = field.value.trim().replace(/^\/+|\/+$/g, '');
        const items = entries.map(entry => ({
            path: entry.path,
            destination: (prefix ? prefix + '/' : '') + entryName(entry),
            etag: entry.etag,
            directory: !!entry.directory,
        }));
        void runBatchRaw('move', items);
    });
    field.focus();
}

function promptReplace(entry) {
    const field = element('input');
    field.type = 'file';
    field.id = 'replacement';
    field.required = true;
    const label = element('label', '', '选择替换文件');
    label.htmlFor = field.id;
    showDialog('替换文件', [label, field, element('p', 'detail-path', '当前版本会保存在回收站。')],
        [cancelButton(() => showEntry(entry)), submitButton('替换')], () => {
            if (field.files.length) void uploadFiles([field.files[0]], entry);
        });
}

async function mutate(action, entry, success, extra = {}) {
    const url = objectURL(action);
    await write(success, () => request(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ path: entry.path, etag: entry.etag, trashId: entry.trashId, directory: !!entry.directory, ...extra }),
    }));
}

async function runBatch(action, entries) {
    const items = entries.map(entry => ({
        path: entry.path,
        etag: entry.etag,
        trashId: entry.trashId,
        directory: !!entry.directory,
    }));
    await runBatchRaw(action, items);
}

async function runBatchRaw(action, items) {
    let summary = '批量操作完成。';
    await write('', async () => {
        const result = await request(objectURL('batch'), {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ action, items }),
        });
        state.selected.clear();
        if (result.failed && result.failed.length > 0) {
            summary = `已完成 ${result.succeeded} 项，失败 ${result.failed.length} 项。`;
            throw new Error(summary);
        }
        summary = `已成功处理 ${result.succeeded} 项。`;
    });
    if (summary && !byId('status').classList.contains('error')) status(summary);
}

function putFileWithProgress(url, file, headers, onProgress) {
    return new Promise((resolve, reject) => {
        const xhr = new XMLHttpRequest();
        xhr.open('PUT', url, true);
        for (const [key, value] of Object.entries(headers)) xhr.setRequestHeader(key, value);
        xhr.upload.onprogress = event => {
            if (event.lengthComputable) onProgress(event.loaded, event.total);
        };
        xhr.onload = () => {
            if (xhr.status >= 200 && xhr.status < 300) {
                onProgress(file.size, file.size);
                resolve();
                return;
            }
            let code = '';
            try { code = JSON.parse(xhr.responseText).error || ''; } catch {}
            const message = problems[code] || '上传失败（' + xhr.status + '）。';
            if (xhr.status === 401 && state.library) signIn(message);
            reject(new Error(message));
        };
        xhr.onerror = () => reject(new Error('网络连接中断。'));
        xhr.send(file);
    });
}

async function uploadFiles(files, replacement) {
    if (!files.length || state.trash) return;
    const folder = state.folder;
    const progressWrap = byId('upload-progress');
    const progressText = byId('upload-progress-text');
    const progressPct = byId('upload-progress-pct');
    const progressBar = byId('upload-progress-bar');
    const totalBytes = files.reduce((sum, f) => sum + Math.max(1, f.size), 0);
    const loadedPerFile = new Array(files.length).fill(0);
    const updateProgress = () => {
        const done = loadedPerFile.reduce((a, b) => a + b, 0);
        const pct = Math.min(100, Math.round((done / totalBytes) * 100));
        progressPct.textContent = pct + '%';
        progressBar.style.width = pct + '%';
    };

    progressWrap.hidden = false;
    progressText.textContent = replacement ? '正在替换 ' + replacement.path : `正在上传 ${files.length} 个文件…`;
    updateProgress();

    await write(replacement ? '文件已替换。' : '已上传 ' + files.length + ' 个文件。', async () => {
        const failures = [];
        let cursor = 0;
        const worker = async () => {
            while (cursor < files.length) {
                const index = cursor++;
                const file = files[index];
                const targetPath = replacement?.path || (folder ? folder + '/' : '') + file.name;
                try {
                    await putFileWithProgress(
                        objectURL('file', { path: targetPath }),
                        file,
                        replacement ? { 'If-Match': replacement.etag } : { 'If-None-Match': '*' },
                        loaded => {
                            loadedPerFile[index] = loaded;
                            updateProgress();
                        },
                    );
                } catch (error) {
                    if (!state.library) throw error;
                    failures.push(file.name + '：' + error.message);
                }
            }
        };
        await Promise.all([worker(), ...(files.length > 1 ? [worker()] : [])]);
        if (failures.length) throw new Error(failures.join(' '));
    }).finally(() => {
        progressWrap.hidden = true;
    });
}

async function write(success, operation) {
    if (state.writing) return;
    if (dialog.open) dialog.close();
    state.writing = true;
    renderRows();
    status('正在处理…');
    try {
        await operation();
        if (success) status(success);
    } catch (error) {
        status(error.message, true);
    } finally {
        if (state.library) await load(false, true);
        state.writing = false;
        if (state.library) renderRows();
    }
}

for (const node of document.querySelectorAll('[data-icon]')) setIcon(node, node.dataset.icon);
byId('trash').addEventListener('click', () => select(state.library, '', true));
byId('refresh').addEventListener('click', () => load());
byId('more').addEventListener('click', () => load(true));
byId('upload').addEventListener('click', () => uploadInput.click());
byId('mkdir').addEventListener('click', promptMkdir);
byId('view-toggle').addEventListener('click', () => {
    state.gridView = !state.gridView;
    renderNavigation();
    renderRows();
});
byId('empty-trash').addEventListener('click', () => {
    if (!state.library || !state.trash) return;
    confirm('清空回收站', '确认永久清空「' + state.library.name + '」回收站中的全部文件？此操作不可撤销。', '清空回收站', () =>
        write('回收站已清空。', () => request(objectURL('trash/empty'), { method: 'POST' })),
    );
});
byId('dialog-close').addEventListener('click', () => dialog.close());
selectAll.addEventListener('change', () => {
    const query = search.value.trim().toLocaleLowerCase();
    const visible = state.serverQuery ? state.entries : state.entries.filter(e => e.path.toLocaleLowerCase().includes(query));
    if (selectAll.checked) {
        for (const entry of visible) state.selected.set(entryKey(entry), entry);
    } else {
        for (const entry of visible) state.selected.delete(entryKey(entry));
    }
    renderRows();
});
search.addEventListener('input', () => {
    if (!search.value.trim() && state.serverQuery) {
        state.serverQuery = '';
        void load();
        return;
    }
    renderRows();
});
search.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !state.trash) {
        event.preventDefault();
        state.serverQuery = search.value.trim();
        void load();
    }
});
uploadInput.addEventListener('change', () => {
    const files = [...uploadInput.files];
    uploadInput.value = '';
    void uploadFiles(files);
});

const dropzone = byId('dropzone');
dropzone.addEventListener('dragover', event => {
    if (state.trash || state.writing) return;
    event.preventDefault();
    dropzone.classList.add('drag-over');
});
dropzone.addEventListener('dragleave', () => dropzone.classList.remove('drag-over'));
dropzone.addEventListener('drop', event => {
    dropzone.classList.remove('drag-over');
    if (state.trash || state.writing) return;
    event.preventDefault();
    const files = [...(event.dataTransfer?.files || [])];
    if (files.length) void uploadFiles(files);
});

loginForm.addEventListener('submit', async event => {
    event.preventDefault();
    const submit = loginForm.querySelector('button[type="submit"]');
    submit.disabled = true;
    try {
        await request('/api/v1/session', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ token: byId('token').value.trim() }),
        });
        loginForm.reset();
        await openWorkspace();
    } catch (error) {
        signIn(error.message);
    } finally {
        submit.disabled = false;
    }
});

byId('logout').addEventListener('click', async () => {
    try {
        await request('/api/v1/session', { method: 'DELETE' });
        signIn();
    } catch (error) {
        status(error.message, true);
    }
});

request('/api/v1/session')
    .then(session => session.authenticated ? openWorkspace() : signIn())
    .catch(error => signIn(error.message));
