const API = '/api/transacciones';
const SIZE = 10;
let page = 0;
let editingId = null; // null = creando

const tbody = document.querySelector('#transactionsTable tbody');
const prevBtn = document.getElementById('prevBtn');
const nextBtn = document.getElementById('nextBtn');
const pageNum = document.getElementById('pageNum');
const msg = document.getElementById('msg');
const err = document.getElementById('err');
const dialog = document.getElementById('formDialog');
const form = document.getElementById('txForm');
const formTitle = document.getElementById('formTitle');
const formErr = document.getElementById('formErr');
const saveBtn = document.getElementById('saveBtn');

const money = new Intl.NumberFormat('es-CO', { style: 'currency', currency: 'COP' });
const FIELDS = ['tipo', 'monto', 'fecha', 'estado', 'metodoPago', 'referencia',
    'categoriaId', 'idSocio', 'createdBy', 'descripcion'];
const INT_FIELDS = ['categoriaId', 'idSocio', 'createdBy'];

function show(el, text) {
    msg.textContent = '';
    err.textContent = '';
    if (el) el.textContent = text;
}

async function errorMessage(res) {
    try {
        const body = await res.json();
        return body.message || `Error ${res.status}`;
    } catch {
        return `Error ${res.status}`;
    }
}

// La API exige X-API-Key cuando el servidor tiene API_KEY. Se pide una vez y queda en la pestaña.
function withApiKey(options = {}) {
    const key = sessionStorage.getItem('apiKey');
    return key ? { ...options, headers: { ...(options.headers || {}), 'X-API-Key': key } } : options;
}

async function request(url, options) {
    let res = await fetch(url, withApiKey(options));
    if (res.status === 401) {
        const key = prompt('Clave de la API (X-API-Key):');
        if (key) {
            sessionStorage.setItem('apiKey', key.trim());
            res = await fetch(url, withApiKey(options));
        }
    }
    if (!res.ok) throw new Error(await errorMessage(res));
    return res.json();
}

function cell(row, value) {
    const td = row.insertCell();
    td.textContent = value ?? '';
    return td;
}

function button(text, className, onClick) {
    const btn = document.createElement('button');
    btn.textContent = text;
    btn.className = className;
    btn.addEventListener('click', onClick);
    return btn;
}

async function loadResumen() {
    try {
        const r = await request(`${API}/resumen`);
        document.getElementById('sumIngresos').textContent = money.format(r.ingresos);
        document.getElementById('sumGastos').textContent = money.format(r.gastos);
        const saldo = document.getElementById('sumSaldo');
        saldo.textContent = money.format(r.saldo);
        saldo.className = r.saldo < 0 ? 'gasto' : 'ingreso';
    } catch (e) {
        show(err, e.message || 'No se pudo cargar el resumen');
    }
}

async function load(p) {
    try {
        const data = await request(`${API}?page=${p}&size=${SIZE}`);

        // Si se borró el último registro de la página, retroceder una.
        if (data.content.length === 0 && p > 0) return load(p - 1);

        page = data.page;
        tbody.innerHTML = '';
        for (const t of data.content) {
            const row = tbody.insertRow();
            cell(row, t.id);
            cell(row, t.tipo).className = t.tipo;
            cell(row, money.format(t.monto)).className = 'num';
            cell(row, t.fecha);
            cell(row, t.descripcion);
            cell(row, t.metodoPago);
            cell(row, t.categoriaId);
            cell(row, t.referencia);
            cell(row, t.createdBy);
            cell(row, t.idSocio);
            cell(row, t.estado).className = `estado-${t.estado}`;
            const acciones = row.insertCell();
            acciones.className = 'acciones';
            acciones.append(
                button('Editar', 'edit', () => openForm(t.id)),
                button('Eliminar', 'delete', () => remove(t.id)));
        }
        if (data.content.length === 0) {
            const td = tbody.insertRow().insertCell();
            td.colSpan = 12;
            td.textContent = 'No hay transacciones';
        }

        pageNum.textContent = `${data.page + 1} de ${Math.max(data.totalPages, 1)} (${data.totalElements} registros)`;
        prevBtn.disabled = data.first;
        nextBtn.disabled = data.last;
    } catch (e) {
        show(err, e.message || 'No se pudo cargar la informacion');
    }
}

function refresh() {
    return Promise.all([load(page), loadResumen()]);
}

async function openForm(id = null) {
    show();
    formErr.textContent = '';
    form.reset();
    editingId = id;
    if (id === null) {
        formTitle.textContent = 'Nueva transacción';
        form.fecha.value = new Date().toLocaleDateString('en-CA'); // yyyy-MM-dd local
    } else {
        formTitle.textContent = `Editar transacción ${id}`;
        try {
            const t = await request(`${API}/${id}`);
            for (const f of FIELDS) form[f].value = t[f] ?? '';
        } catch (e) {
            show(err, e.message || 'No se pudo cargar la transaccion');
            return;
        }
    }
    dialog.showModal();
}

function formBody() {
    const body = {};
    for (const f of FIELDS) {
        const v = form[f].value.trim();
        if (v === '') body[f] = null;
        else if (INT_FIELDS.includes(f)) body[f] = parseInt(v, 10);
        else if (f === 'monto') body[f] = Number(v);
        else body[f] = v;
    }
    return body;
}

form.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    formErr.textContent = '';
    if (!form.checkValidity()) {
        const invalid = form.querySelector(':invalid');
        formErr.textContent = `Revise el campo "${invalid.closest('label').firstChild.textContent.trim()}": ${invalid.validationMessage}`;
        invalid.focus();
        return;
    }
    saveBtn.disabled = true;
    try {
        const creating = editingId === null;
        const t = await request(creating ? API : `${API}/${editingId}`, {
            method: creating ? 'POST' : 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(formBody()),
        });
        dialog.close();
        if (creating) page = 0; // las nuevas aparecen arriba (orden fecha DESC)
        await refresh();
        show(msg, `Transaccion ${t.id} ${creating ? 'creada' : 'actualizada'} correctamente`);
    } catch (e) {
        formErr.textContent = e.message || 'No se pudo guardar';
    } finally {
        saveBtn.disabled = false;
    }
});

async function remove(id) {
    if (!confirm(`¿Eliminar la transaccion ${id}?`)) return;
    try {
        const body = await request(`${API}/${id}`, { method: 'DELETE' });
        await refresh();
        show(msg, body.message);
    } catch (e) {
        show(err, e.message || 'No se pudo eliminar');
    }
}

document.getElementById('newBtn').addEventListener('click', () => openForm());
document.getElementById('cancelBtn').addEventListener('click', () => dialog.close());
prevBtn.addEventListener('click', () => { show(); load(page - 1); });
nextBtn.addEventListener('click', () => { show(); load(page + 1); });

refresh();
