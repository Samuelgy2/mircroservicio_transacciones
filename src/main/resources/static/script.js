const API = '/api/transacciones';
const SIZE = 10;
const FIELDS = ['tipo', 'monto', 'fecha', 'estado', 'metodoPago', 'referencia',
    'categoriaId', 'idSocio', 'createdBy', 'descripcion'];
const INT_FIELDS = ['categoriaId', 'idSocio', 'createdBy'];

const $ = (id) => document.getElementById(id);
const money = new Intl.NumberFormat('es-CO', { style: 'currency', currency: 'COP', maximumFractionDigits: 2 });
const fechaCorta = new Intl.DateTimeFormat('es-CO', { day: '2-digit', month: 'short', year: 'numeric', timeZone: 'UTC' });

let page = 0;
let editingId = null;         // null = creando
let categorias = [];          // [{id, nombre, tipo}]
let nombresCategoria = new Map();

// ── Toasts ────────────────────────────────────────────────
function toast(texto, tipo = 'success') {
    const el = document.createElement('div');
    el.className = `toast ${tipo}`;
    el.textContent = texto;
    $('toasts').append(el);
    setTimeout(() => el.remove(), 4000);
}

// ── Modales ───────────────────────────────────────────────
function abrir(modal) { modal.hidden = false; }
function cerrar(modal) { modal.hidden = true; }
document.querySelectorAll('.modal-overlay').forEach((overlay) => {
    overlay.addEventListener('click', (e) => {
        if (e.target === overlay || e.target.closest('[data-close]')) cerrar(overlay);
    });
});
document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') document.querySelectorAll('.modal-overlay:not([hidden])').forEach(cerrar);
});

// ── Clave de la API ───────────────────────────────────────
// Varias peticiones pueden recibir 401 a la vez: todas esperan la misma ventana.
let pedidoClave = null;
// Si el usuario cancela, no se vuelve a preguntar hasta que pulse "Clave de la API".
let claveCancelada = false;
function pedirClave() {
    if (pedidoClave) return pedidoClave;
    pedidoClave = new Promise((resolve) => {
        const modal = $('keyModal');
        const input = $('keyInput');
        input.value = '';
        abrir(modal);
        setTimeout(() => input.focus(), 50);
        const terminar = (clave) => {
            $('keyForm').onsubmit = null;
            observer.disconnect();
            cerrar(modal);
            pedidoClave = null;
            claveCancelada = !clave;
            resolve(clave);
        };
        $('keyForm').onsubmit = (e) => {
            e.preventDefault();
            const clave = input.value.trim();
            if (clave) sessionStorage.setItem('apiKey', clave);
            terminar(clave || null);
        };
        // Cerrar con Cancelar, la X, Escape o clic fuera = sin clave.
        const observer = new MutationObserver(() => { if (modal.hidden) terminar(null); });
        observer.observe(modal, { attributes: true, attributeFilter: ['hidden'] });
    });
    return pedidoClave;
}

function conClave(options = {}) {
    const clave = sessionStorage.getItem('apiKey');
    return clave ? { ...options, headers: { ...(options.headers || {}), 'X-API-Key': clave } } : options;
}

async function mensajeError(res) {
    try {
        const body = await res.json();
        return body.message || `Error ${res.status}`;
    } catch {
        return `Error ${res.status}`;
    }
}

/** fetch con la clave; ante 401 pide la clave una vez y reintenta. Lanza Error con .status. */
async function request(url, options) {
    let res = await fetch(url, conClave(options));
    if (res.status === 401) {
        sessionStorage.removeItem('apiKey');
        const clave = claveCancelada ? null : await pedirClave();
        if (!clave) throw Object.assign(new Error('Se necesita la clave de la API para ver los datos'), { status: 401 });
        res = await fetch(url, conClave(options));
    }
    if (!res.ok) throw Object.assign(new Error(await mensajeError(res)), { status: res.status });
    return res.json();
}

// ── Estado del servicio ───────────────────────────────────
async function comprobarEstado() {
    const status = $('status');
    try {
        const res = await fetch('/actuator/health');
        const ok = res.ok && (await res.json()).status === 'UP';
        status.className = `status ${ok ? 'ok' : 'down'}`;
        $('statusText').textContent = ok ? 'Servicio activo' : 'Servicio con fallas';
    } catch {
        status.className = 'status down';
        $('statusText').textContent = 'Sin conexión';
    }
}

// ── Datos ─────────────────────────────────────────────────
async function cargarCategorias() {
    try {
        categorias = await request('/api/categorias');
        nombresCategoria = new Map(categorias.map((c) => [c.id, c.nombre]));
    } catch {
        categorias = [];
    }
}

async function cargarResumen() {
    try {
        const r = await request(`${API}/resumen`);
        $('sumIngresos').textContent = money.format(r.ingresos);
        $('sumGastos').textContent = money.format(r.gastos);
        $('sumSaldo').textContent = money.format(r.saldo);
        $('sumSaldo').classList.toggle('negativo', r.saldo < 0);
    } catch (e) {
        if (e.status !== 401) toast(e.message || 'No se pudo cargar el resumen', 'error');
    }
}

function celda(fila, contenido, clase) {
    const td = fila.insertCell();
    if (clase) td.className = clase;
    if (contenido instanceof Node) td.append(contenido);
    else td.textContent = contenido ?? '—';
    return td;
}

function etiqueta(texto, clase) {
    const span = document.createElement('span');
    span.className = clase;
    span.textContent = texto;
    return span;
}

function botonIcono(icono, titulo, clase, onClick) {
    const btn = document.createElement('button');
    btn.type = 'button';
    btn.className = `icon-btn ${clase}`;
    btn.title = titulo;
    btn.setAttribute('aria-label', titulo);
    btn.innerHTML = `<svg class="icon"><use href="#${icono}"/></svg>`;
    btn.addEventListener('click', onClick);
    return btn;
}

function filaVacia(icono, texto) {
    const tbody = $('tbody');
    tbody.innerHTML = '';
    const td = tbody.insertRow().insertCell();
    td.colSpan = 9;
    td.className = 'empty';
    td.innerHTML = `<div>${icono}</div><p></p>`;
    td.querySelector('p').textContent = texto;
}

async function cargarPagina(p) {
    let data;
    try {
        data = await request(`${API}?page=${p}&size=${SIZE}`);
    } catch (e) {
        filaVacia('🔒', e.message || 'No se pudo cargar la información');
        $('subtitle').textContent = 'Sin datos';
        return;
    }
    // Si se borró el último registro de la página, retroceder una.
    if (data.content.length === 0 && p > 0) return cargarPagina(p - 1);

    page = data.page;
    $('subtitle').textContent = `${data.totalElements} transacciones registradas · servidas por el microservicio Java`;

    const tbody = $('tbody');
    tbody.innerHTML = '';
    if (data.content.length === 0) filaVacia('📭', 'No hay transacciones que mostrar');

    for (const t of data.content) {
        const fila = tbody.insertRow();
        const esIngreso = t.tipo === 'ingreso';
        if (t.estado === 'anulada') fila.className = 'anulada';

        celda(fila, t.id, 'id');
        celda(fila, fechaCorta.format(new Date(`${t.fecha}T00:00:00Z`)), 'fecha');
        celda(fila, etiqueta(esIngreso ? 'Ingreso' : 'Gasto', `badge ${t.tipo}`));
        celda(fila, t.categoriaId ? etiqueta(nombresCategoria.get(t.categoriaId) ?? `#${t.categoriaId}`, 'chip cat') : '—');
        celda(fila, `${esIngreso ? '+' : '−'}${money.format(t.monto)}`, `monto ${t.tipo}`);
        celda(fila, t.descripcion, 'desc');
        celda(fila, t.metodoPago ? etiqueta(t.metodoPago, 'chip gray') : '—');
        celda(fila, etiqueta(t.estado, `badge ${t.estado}`));

        const acciones = document.createElement('div');
        acciones.className = 'actions';
        acciones.append(botonIcono('i-pencil', 'Editar', '', () => abrirFormulario(t.id)));
        if (t.estado !== 'anulada') {
            acciones.append(botonIcono('i-ban', 'Anular', 'warn', () => confirmarAnular(t)));
        }
        acciones.append(botonIcono('i-trash', 'Eliminar', 'danger', () => confirmarEliminar(t)));
        celda(fila, acciones, 'right');
    }

    const desde = data.totalElements === 0 ? 0 : data.page * data.size + 1;
    const hasta = data.page * data.size + data.content.length;
    $('pagerInfo').textContent = `Mostrando ${desde}–${hasta} de ${data.totalElements} transacciones`;
    $('prevBtn').disabled = data.first;
    $('nextBtn').disabled = data.last;
}

async function refrescar() {
    if (categorias.length === 0) await cargarCategorias();
    await Promise.all([cargarPagina(page), cargarResumen()]);
}

// ── Formulario ────────────────────────────────────────────
const form = $('txForm');

function llenarCategorias(tipo, seleccionada) {
    const select = form.categoriaId;
    select.innerHTML = '<option value="">Sin categoría</option>';
    for (const c of categorias.filter((c) => c.tipo === tipo)) {
        select.add(new Option(c.nombre, c.id));
    }
    // Si la transaccion tiene una categoria inactiva o de otro tipo, no se pierde al editar.
    if (seleccionada && !categorias.some((c) => c.id === seleccionada && c.tipo === tipo)) {
        select.add(new Option(nombresCategoria.get(seleccionada) ?? `Categoría #${seleccionada}`, seleccionada));
    }
    select.value = seleccionada ?? '';
}

form.tipo.addEventListener('change', () => llenarCategorias(form.tipo.value, null));

async function abrirFormulario(id = null) {
    $('formErr').textContent = '';
    form.reset();
    editingId = id;
    if (id === null) {
        $('formTitle').textContent = '➕ Nueva Transacción';
        $('saveBtn').textContent = 'Guardar Transacción';
        form.fecha.value = new Date().toLocaleDateString('en-CA'); // yyyy-MM-dd local
        form.createdBy.value = '';
        form.idSocio.value = '';
        llenarCategorias(form.tipo.value, null);
    } else {
        $('formTitle').textContent = `✏️ Editar transacción #${id}`;
        $('saveBtn').textContent = 'Guardar cambios';
        try {
            const t = await request(`${API}/${id}`);
            for (const f of FIELDS) form[f].value = t[f] ?? '';
            llenarCategorias(t.tipo, t.categoriaId);
        } catch (e) {
            toast(e.message || 'No se pudo cargar la transacción', 'error');
            return;
        }
    }
    abrir($('formModal'));
}

function cuerpoFormulario() {
    const body = {};
    for (const f of FIELDS) {
        const v = String(form[f].value).trim();
        if (v === '') body[f] = null;
        else if (INT_FIELDS.includes(f)) body[f] = parseInt(v, 10);
        else if (f === 'monto') body[f] = Number(v);
        else body[f] = v;
    }
    return body;
}

form.addEventListener('submit', async (ev) => {
    ev.preventDefault();
    $('formErr').textContent = '';
    if (!form.checkValidity()) {
        const invalido = form.querySelector(':invalid');
        const nombre = invalido.closest('label')?.querySelector('.lbl')?.textContent.replace('*', '').trim() ?? invalido.name;
        $('formErr').textContent = `Revisa el campo "${nombre}": ${invalido.validationMessage}`;
        invalido.focus();
        return;
    }
    $('saveBtn').disabled = true;
    try {
        const creando = editingId === null;
        const t = await request(creando ? API : `${API}/${editingId}`, {
            method: creando ? 'POST' : 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(cuerpoFormulario()),
        });
        cerrar($('formModal'));
        if (creando) page = 0; // las nuevas aparecen arriba (orden fecha DESC)
        await refrescar();
        toast(`Transacción #${t.id} ${creando ? 'registrada' : 'actualizada'} correctamente`);
    } catch (e) {
        $('formErr').textContent = e.message || 'No se pudo guardar';
    } finally {
        $('saveBtn').disabled = false;
    }
});

// ── Anular / eliminar ─────────────────────────────────────
function confirmar(titulo, texto, textoBoton, accion) {
    $('confirmTitle').textContent = titulo;
    $('confirmText').textContent = texto;
    const ok = $('confirmOk');
    ok.textContent = textoBoton;
    ok.onclick = async () => {
        ok.disabled = true;
        try {
            await accion();
        } finally {
            ok.disabled = false;
        }
    };
    abrir($('confirmModal'));
}

function confirmarAnular(t) {
    confirmar(`🚫 Anular transacción #${t.id}`,
        'Seguirá en el historial, pero deja de contar en los totales.',
        'Sí, anular', async () => {
            try {
                const actual = await request(`${API}/${t.id}`);
                const body = Object.fromEntries(FIELDS.map((f) => [f, actual[f] ?? null]));
                body.estado = 'anulada';
                await request(`${API}/${t.id}`, {
                    method: 'PUT',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(body),
                });
                cerrar($('confirmModal'));
                await refrescar();
                toast(`Transacción #${t.id} anulada`);
            } catch (e) {
                cerrar($('confirmModal'));
                toast(e.message || 'No se pudo anular', 'error');
            }
        });
}

function confirmarEliminar(t) {
    confirmar(`🗑 Eliminar transacción #${t.id}`,
        'Se borra de Ruta contable y no se puede deshacer.',
        'Sí, eliminar', async () => {
            try {
                const body = await request(`${API}/${t.id}`, { method: 'DELETE' });
                cerrar($('confirmModal'));
                await refrescar();
                toast(body.message || `Transacción #${t.id} eliminada`);
            } catch (e) {
                if (e.status === 409 && t.estado !== 'anulada') {
                    // Ligada a pagos, facturas o compras: se ofrece anularla.
                    confirmarAnular(t);
                    $('confirmText').textContent = `${e.message}`;
                } else {
                    cerrar($('confirmModal'));
                    toast(e.message || 'No se pudo eliminar', 'error');
                }
            }
        });
}

// ── Información de integraciones ──────────────────────────
const INFO = {
    bot: {
        titulo: '🤖 Bot de Telegram',
        html: `<p>El mismo CRUD desde el celular. Lo que se registra en el bot aparece aquí y en Ruta contable,
            porque todos usan la tabla <code>transactions</code> de Supabase.</p>
            <table>
                <tr><td>/gasto 45000 arbitraje</td><td>Registra un gasto (la categoría se reconoce por nombre)</td></tr>
                <tr><td>/ingreso 100.000 cuotas</td><td>Registra un ingreso</td></tr>
                <tr><td>/nuevo</td><td>Paso a paso con botones</td></tr>
                <tr><td>/ultimas · /ver 12</td><td>Consulta</td></tr>
                <tr><td>/buscar · /resumen</td><td>Búsqueda y totales del mes</td></tr>
                <tr><td>/editar · /anular · /eliminar</td><td>Cambios con confirmación</td></tr>
            </table>
            <p>Solo responde a los chats autorizados y avisa a los demás de cada cambio.</p>`,
    },
    api: {
        titulo: '🧩 API REST',
        html: `<p>Todas las rutas exigen la cabecera <code>X-API-Key</code>.</p>
            <table>
                <tr><td>GET /api/transacciones</td><td>Lista paginada (?page=0&amp;size=10)</td></tr>
                <tr><td>GET /api/transacciones/{id}</td><td>Una transacción</td></tr>
                <tr><td>GET /api/transacciones/resumen</td><td>Ingresos, gastos y saldo confirmados</td></tr>
                <tr><td>POST /api/transacciones</td><td>Crear (201)</td></tr>
                <tr><td>PUT /api/transacciones/{id}</td><td>Reemplazar campos</td></tr>
                <tr><td>DELETE /api/transacciones/{id}</td><td>Eliminar (409 si está ligada a pagos)</td></tr>
                <tr><td>GET /api/categorias</td><td>Categorías activas (solo lectura)</td></tr>
                <tr><td>GET /actuator/health</td><td>Estado del servicio (sin clave)</td></tr>
            </table>`,
    },
};

document.querySelectorAll('[data-info]').forEach((btn) => {
    btn.addEventListener('click', () => {
        const info = INFO[btn.dataset.info];
        $('infoTitle').textContent = info.titulo;
        $('infoBody').innerHTML = info.html;
        cerrarMenu();
        abrir($('infoModal'));
    });
});

// ── Menú lateral (móvil) ──────────────────────────────────
function cerrarMenu() {
    $('sidebar').classList.remove('open');
    $('overlay').classList.remove('open');
}
$('menuBtn').addEventListener('click', () => {
    $('sidebar').classList.toggle('open');
    $('overlay').classList.toggle('open');
});
$('overlay').addEventListener('click', cerrarMenu);

// ── Eventos ───────────────────────────────────────────────
$('newBtn').addEventListener('click', () => abrirFormulario());
$('refreshBtn').addEventListener('click', () => refrescar().then(() => toast('Datos actualizados')));
$('prevBtn').addEventListener('click', () => cargarPagina(page - 1));
$('nextBtn').addEventListener('click', () => cargarPagina(page + 1));
$('keyBtn').addEventListener('click', async () => {
    cerrarMenu();
    claveCancelada = false;
    if (await pedirClave()) {
        categorias = [];
        await refrescar();
        toast('Clave guardada');
    }
});
$('forgetKeyBtn').addEventListener('click', () => {
    sessionStorage.removeItem('apiKey');
    toast('Clave olvidada en esta pestaña');
});

comprobarEstado();
refrescar();
