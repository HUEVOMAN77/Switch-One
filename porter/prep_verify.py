"""Verificación final de una preparación y progreso honesto (KYVREN, preparación rápida).

La meta es que la primera preparación sea rápida (~5 min en juegos que no son
enormes, medido en el teléfono, nunca prometido) y que ningún juego quede
«listo» repitiendo los errores de 2026-12-13/14: bundle de shaders a medias
marcado listo (Ori), escena negra por texturas CPU nunca subidas (FighterZ),
alfa de present en 0, audio SDK 4 deformado y driver Turnip incompatible en
bucle. La reutilización de caché y las excepciones aprendidas viven en
porter/phone_port.py y porter/universal.py; este módulo es la última puerta
antes de marcar listo y el texto de progreso que no inventa tiempos.

Qué se puede verificar sin jugar, y qué no: el paquete armado (manifiesto,
env.txt sin filas contradictorias ni audio silenciado, game.cfg con las
excepciones aplicadas, bundle de shaders completo según su reporte) sí. La
imagen y el audio reales solo los prueba el juego corriendo en el teléfono:
si hay un registro de corrida anterior, su veredicto se lee de las líneas que
el host ya escribe (frame probe, presents shown, audren); si no lo hay, el
registro de verificación dice «sin verificar en el teléfono» en vez de
afirmar un 100 % que nadie vio. Un problema estructural bloquea el listo; la
falta de corrida previa no, porque bloquearla haría imposible la primera
preparación de cualquier juego.
"""
import json
import re
from pathlib import Path

RECORD_FILE = 'verificacion-preparacion.txt'

# Las líneas del host que prueban imagen/audio (gfx_vk_present.c frame probe y
# replay, hle_audren.c): se leen, no se inventan frases nuevas.
_FRAME_PROBE = re.compile(r'frame probe (\d+): crop readback .*non-black ([\d.]+)%, brightest (\d+), '
                          r'alpha min (\d+) max (\d+)')
_TARGET_PROBE = re.compile(r'target probe (\d+): .* used (\d+) .*non-black ([\d.]+)%')
_REPLAY = re.compile(r'draws (\d+), skipped \(no program (\d+).*presents shown (\d+), no image (\d+)')
_AUDREN_RENDERED = re.compile(r'audren: rendered (\d+) frames, (\d+) of them not silent')
_AUDREN_OPEN = re.compile(r'audren: OpenAudioRenderer')
_AUDREN_NO_SOUND = ('no DeviceSink', 'the game will have no sound', 'renderer sample rate')


def eta_seconds(done, total, elapsed):
    """Segundos que quedan a la tasa medida, o None si todavía no se puede
    decir sin inventar: sin total, sin avance, con menos de 10 s medidos o
    con menos del 5 % hecho, la tasa es ruido y el progreso honesto es el
    conteo solo."""
    try:
        done, total, elapsed = float(done), float(total), float(elapsed)
    except (TypeError, ValueError):
        return None
    if total <= 0 or done <= 0 or done >= total or elapsed < 10 or done / total < 0.05:
        return None
    return (total - done) * elapsed / done


def eta_text(done, total, elapsed):
    """«quedan ~N min a la tasa medida» (o ~N s), o '' si no hay tasa medida.
    Redondea hacia arriba al minuto: prometer de menos es el error que esto
    viene a evitar."""
    eta = eta_seconds(done, total, elapsed)
    if eta is None:
        return ''
    if eta < 90:
        return f'quedan ~{max(1, round(eta))} s a la tasa medida'
    return f'quedan ~{max(1, -(-int(eta) // 60))} min a la tasa medida'


def run_log_verdict(text):
    """Lo que un registro de corrida prueba de imagen, audio, alfa y driver.

    Devuelve un dict con veredictos 'ok' / 'problema' / 'sin-datos' y la
    evidencia numérica leída. Una pantalla de carga negra no es un problema:
    la imagen solo se marca problema con presents ya mostrados y draws
    reales, o con sondas tardías (present >= 600) casi sin píxeles."""
    text = text or ''
    probes = [(int(n), float(nb), int(br), int(amax))
              for n, nb, br, _amin, amax in _FRAME_PROBE.findall(text)]
    late = [p for p in probes if p[0] >= 600]
    replay = _REPLAY.findall(text)
    draws = int(replay[-1][0]) if replay else 0
    no_program = int(replay[-1][1]) if replay else 0
    shown = int(replay[-1][2]) if replay else 0
    no_image = int(replay[-1][3]) if replay else 0
    targets_zero = [int(u) for _n, u, nb in _TARGET_PROBE.findall(text)
                    if float(nb) == 0.0 and int(u) >= 100]
    image, image_why = 'sin-datos', 'sin sonda de imagen en el registro'
    if late and max(p[1] for p in late) >= 5.0:
        image, image_why = 'ok', f'sonda tardía con {max(p[1] for p in late):.1f}% de píxeles no negros'
    elif shown > 0 and draws > 0 and late and max(p[1] for p in late) <= 2.0:
        image = 'problema'
        image_why = (f'presents mostrados ({shown}) y draws ({draws}) con la sonda tardía en '
                     f'{max(p[1] for p in late):.1f}% no negro: escena negra')
    elif shown == 0 and no_image > 0 and no_program > 0:
        image = 'problema'
        image_why = f'presents shown 0, no image {no_image}, draws saltados sin programa {no_program}'
    alpha = 'sin-datos'
    if probes:
        # El host ya fuerza alfa 1 en la imagen presentada y composite OPAQUE
        # (gfx_vk_present.c); si el registro aún muestra alfa max 0 con RGB
        # presente, ese host es viejo y repreparar con el actual lo corrige.
        alpha = 'problema' if any(p[3] == 0 and p[2] > 0 for p in probes) else 'ok'
    rendered = _AUDREN_RENDERED.findall(text)
    audio, audio_why = 'sin-datos', 'sin líneas de audio en el registro'
    if any(s in text for s in _AUDREN_NO_SOUND):
        audio, audio_why = 'problema', 'el registro dice que el juego no tendrá sonido (DeviceSink/tasa)'
    elif rendered and int(rendered[-1][1]) > 0:
        audio = 'ok'
        audio_why = f'audren renderizó {rendered[-1][0]} frames, {rendered[-1][1]} no silenciosos'
    elif _AUDREN_OPEN.search(text):
        audio_why = 'el renderer de audio abrió, pero el registro no prueba frames no silenciosos'
    driver = 'problema' if ('CRASH' in text and shown == 0) else 'sin-datos'
    return {'image': image, 'image_why': image_why, 'alpha': alpha,
            'audio': audio, 'audio_why': audio_why, 'driver': driver,
            'probes': probes, 'late_non_black_max': max((p[1] for p in late), default=None),
            'draws': draws, 'shown': shown, 'no_image': no_image,
            'no_program': no_program, 'targets_zero_used': targets_zero,
            'sdk4': 'audren: SDK 4 renderer' in text}


def verify_pack(pack, adjustments=(), bundle_report=None, prev_verdict=None):
    """La puerta final sobre el paquete ya armado: (problemas, notas).

    Problemas = no marcar listo (manifiesto ausente, bundle incompleto según
    su reporte, env.txt con driver automático contradictorio o audio
    silenciado, excepción cfg que no llegó a game.cfg). Notas = lo honesto
    que queda registrado: imagen/audio verificados solo si una corrida
    anterior lo probó; si no, «sin verificar en el teléfono»."""
    pack = Path(pack)
    problems, notes = [], []
    if not (pack / 'nx2a-data.json').is_file():   # datapack.MANIFEST
        problems.append('el paquete no tiene su manifiesto (nx2a-data.json): no quedó armado entero')
    env_rows = []
    env_file = pack / 'env.txt'
    if env_file.is_file():
        env_rows = [line.strip() for line in env_file.read_text(encoding='utf-8', errors='replace').splitlines()
                    if line.strip() and not line.strip().startswith('#')]
    auto = [r for r in env_rows if r.startswith('NX2A_DRIVER_AUTO=')]
    if len({r.split('=', 1)[1] for r in auto}) > 1:
        problems.append(f'env.txt pide drivers automáticos contradictorios ({", ".join(auto)}): '
                        'una sola fila manda')
    for row in env_rows:
        key, _, value = row.partition('=')
        if key in ('DM_AUDIO_MUTE',) and value not in ('', '0'):
            problems.append(f'env.txt silencia el audio ({row}): un juego listo no sale mudo')
        if key == 'DM_AUDIO' and value == '0':
            problems.append('env.txt apaga la salida de audio (DM_AUDIO=0): un juego listo no sale mudo')
    cfg = ''
    cfg_file = pack / 'game.cfg'
    if cfg_file.is_file():
        cfg = cfg_file.read_text(encoding='utf-8', errors='replace')
    # Solo manda el último ajuste de cada clave (usuario > excepción >
    # perfil): verificar uno pisado por otro bloquearía en falso.
    last_cfg = {}
    for adj in adjustments or ():
        if getattr(adj, 'kind', None) == 'cfg':
            last_cfg[adj.value.split('=', 1)[0]] = adj
    for adj in last_cfg.values():
        if adj.value not in cfg:
            problems.append(f'la excepción {adj.value} no llegó a game.cfg: aplicarla o no marcar listo')
    if any(getattr(a, 'kind', None) == 'driver' for a in adjustments or ()) \
            and 'NX2A_DRIVER_AUTO=system' not in env_rows:
        problems.append('el driver seguro aprendido (sistema) no llegó a env.txt')
    if bundle_report is not None:
        try:
            report = json.loads(Path(bundle_report).read_text(encoding='utf-8')) \
                if not isinstance(bundle_report, dict) else bundle_report
        except (OSError, ValueError):
            report = None
            problems.append('el reporte del bundle de shaders no se puede leer: no se marca listo a ciegas')
        if report is not None:
            # El reporte real (shader_products.check_bundle): expected y failed
            # son listas de [clave, etapa/motivo]; completo = sin failed.
            expected_rows = report.get('expected')
            failed_rows = report.get('failed')
            if isinstance(expected_rows, list) and isinstance(failed_rows, list):
                expected, failed = len(expected_rows), len(failed_rows)
                count = expected - failed
                if failed:
                    problems.append(f'bundle de shaders incompleto ({count} de {expected}): '
                                    'preparación incompleta reanudable, no listo')
                elif expected:
                    notes.append(f'shaders: bundle completo verificado ({count} de {expected})')
            else:
                problems.append('el reporte del bundle no tiene el inventario esperado: '
                                'no se marca listo a ciegas')
    verdict = prev_verdict or {}
    if verdict.get('image') == 'ok':
        notes.append(f'imagen: verificada en la corrida anterior ({verdict.get("image_why", "")})')
    elif verdict.get('image') == 'problema':
        notes.append(f'imagen: la corrida anterior salió negra ({verdict.get("image_why", "")}); '
                     'esta preparación aplica lo aprendido y hay que jugarla para verificarla')
    else:
        notes.append('imagen: sin verificar en el teléfono todavía (solo se prueba jugando); '
                     'el alfa de present ya va forzado a 1 y composite OPAQUE en el host')
    if verdict.get('audio') == 'ok':
        notes.append(f'audio: verificado en la corrida anterior ({verdict.get("audio_why", "")})')
    elif verdict.get('audio') == 'problema':
        notes.append(f'audio: la corrida anterior tuvo problema ({verdict.get("audio_why", "")}); '
                     'el renderer SDK 4 ya va directo en el host y hay que jugarlo para verificarlo')
    else:
        notes.append('audio: sin verificar en el teléfono todavía (solo se prueba jugando); '
                     'la ruta SDK 4 ya va directa en el host, sin excepción por juego')
    if auto:
        notes.append(f'driver: {auto[-1]} (el manual del jugador siempre gana; si un driver '
                     'crashea antes de presentar, la app cae al del sistema con el motivo)')
    else:
        notes.append('driver: sin selección automática pedida; manda el manual o el del sistema')
    return problems, notes


def record_text(title_id, problems, notes, elapsed_s=None, reused=()):
    """El registro honesto que viaja en el paquete (verificacion-preparacion.txt):
    qué se verificó, qué no, cuánto tardó medido y qué se reutilizó. La meta
    de ~5 min se nombra como meta medida, no como promesa."""
    lines = [f'Verificación final de la preparación de {title_id}',
             'Meta: primera preparación rápida (~5 min en juegos que no son enormes), '
             'medida en el teléfono; en juegos enormes manda el conteo de shaders y el ETA medido.']
    if elapsed_s is not None:
        lines.append(f'Tiempo de esta preparación: {elapsed_s:.0f} s medidos.')
    for item in reused or ():
        lines.append(f'Reutilizado de caché: {item}')
    if problems:
        lines.append('NO LISTO:')
        lines += [f'- {p}' for p in problems]
    else:
        lines.append('Listo según la verificación del paquete (imagen y audio reales solo '
                     'los prueba jugarlo en el teléfono; ver notas).')
    lines += [f'- {n}' for n in notes]
    return '\n'.join(lines) + '\n'
