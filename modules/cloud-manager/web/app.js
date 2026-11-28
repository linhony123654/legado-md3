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
    destination_exists: '目标位置已存在同名文件。',
    object_changed: '文件已被修改。请刷新列表后再试。',
    condition_required: '缺少文件版本信息。请刷新列表后再试。',
    not_found: '文件或目录已不存在。',
    copy_kept: '副本已写入，源文件的处理结果未确认。请刷新并检查两个位置。',
    file_too_large: '上传文件上限为 256 MiB。',
    copy_too_large: '当前只能移动 5 GiB 以内的文件。',
    upload_incomplete: '上传中断，请重试。',
    storage_error: '云存储操作失败。请检查服务端日志和该目录的权限。',
};

const byId = id => document.getElementById(id);
const loginForm = byId('sign-in-form');
const dialog = byId('file-dialog');
const dialogForm = byId('dialog-form');
const uploadInput = byId('upload-input');
const search = byId('search');
const state = { libraries: [], library: null, folder: '', trash: false, entries: [], cursor: '', loading: false, writing: false };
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
    state.library = null;
    byId('workspace').hidden = true;
    byId('logout').hidden = true;
    byId('sign-in').hidden = false;
    byId('sign-in-error').hidden = !message;
    byId('sign-in-error').textContent = message;
}

function objectURL(suffix, params = {}) {
    const query = new URLSearchParams(params).toString();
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
    state.entries = [];
    state.cursor = '';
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
    byId('location').textContent = parts.at(-1) || library.name;
    byId('date-heading').textContent = state.trash ? '移入时间' : '修改时间';
    byId('upload').hidden = state.trash;
}

function setControls() {
    const disabled = state.writing || state.loading;
    for (const id of ['refresh', 'upload', 'more']) byId(id).disabled = disabled;
    byId('logout').disabled = state.writing;
}

async function load(append = false, preserveStatus = false) {
    const sequence = ++loadSequence;
    const url = objectURL(state.trash ? 'trash' : 'objects', { prefix: state.folder, cursor: append ? state.cursor : '' });
    if (!preserveStatus) status();
    state.loading = true;
    renderRows();
    try {
        const result = await request(url);
        if (sequence !== loadSequence) return;
        const all = append ? [...state.entries, ...result.entries] : result.entries;
        const unique = new Map(all.map(entry => [entry.trashId || (entry.directory ? 'folder:' : 'file:') + entry.path, entry]));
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

function renderRows() {
    const query = search.value.trim().toLocaleLowerCase();
    const entries = state.entries.filter(entry => entry.path.toLocaleLowerCase().includes(query));
    const rows = byId('file-rows');
    rows.replaceChildren();

    for (const entry of entries) {
        const name = state.trash ? entry.path : entryName(entry);
        const row = element('tr');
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
        if (!entry.directory) {
            const actions = button('', 'quiet icon-button', open);
            actions.append(icon('more'));
            actions.setAttribute('aria-label', '操作 ' + name);
            actions.disabled = state.writing;
            actionCell.append(actions);
        }
        row.append(actionCell);
        rows.append(row);
    }

    const empty = byId('empty');
    empty.hidden = entries.length > 0;
    empty.textContent = state.loading ? '正在加载…' :
        query ? '已加载的文件中没有匹配结果。' :
            state.trash ? '此目录的回收站为空。' : '此目录暂无文件。';
    byId('file-count').textContent = state.loading && !entries.length ? '' :
        entries.length + ' 项' + (state.cursor ? '（已加载）' : '');
    byId('more-slot').hidden = !state.cursor;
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
    if (/\.(jpe?g|png|webp|gif|bmp)$/i.test(name) && entry.size <= 24 * 1048576) {
        const image = element('img', 'detail-preview');
        image.alt = name;
        image.addEventListener('error', () => image.replaceWith(element('p', 'detail-path', '图片预览不可用。')));
        image.src = objectURL('file', { path: entry.path, preview: '1' });
        info.unshift(image);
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

function promptMove(entry) {
    const field = element('input');
    field.id = 'destination';
    field.value = entry.path;
    field.required = true;
    field.spellcheck = false;
    const label = element('label', '', '目标路径');
    label.htmlFor = field.id;
    showDialog('改名或移动', [label, field, element('p', 'detail-path', '例如 背景/新文件名.jpg。路径从当前库的根目录算起。')],
        [cancelButton(() => showEntry(entry)), submitButton('保存')], () => {
            if (field.value === entry.path) {
                dialog.close();
                return;
            }
            void mutate('move', entry, '已保存新路径。', { destination: field.value });
        });
    field.focus();
    field.setSelectionRange(field.value.lastIndexOf('/') + 1, field.value.length);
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
        body: JSON.stringify({ path: entry.path, etag: entry.etag, trashId: entry.trashId, ...extra }),
    }));
}

async function uploadFiles(files, replacement) {
    if (!files.length || state.trash) return;
    const folder = state.folder;
    await write(replacement ? '文件已替换。' : '已上传 ' + files.length + ' 个文件。', async () => {
        const failures = [];
        for (const file of files) {
            const path = replacement?.path || (folder ? folder + '/' : '') + file.name;
            try {
                await request(objectURL('file', { path }), {
                    method: 'PUT',
                    headers: replacement ? { 'If-Match': replacement.etag } : { 'If-None-Match': '*' },
                    body: file,
                });
            } catch (error) {
                if (!state.library) throw error;
                failures.push(file.name + '：' + error.message);
            }
        }
        if (failures.length) throw new Error(failures.join(' '));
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
        status(success);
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
byId('dialog-close').addEventListener('click', () => dialog.close());
search.addEventListener('input', renderRows);
uploadInput.addEventListener('change', () => {
    const files = [...uploadInput.files];
    uploadInput.value = '';
    void uploadFiles(files);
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
