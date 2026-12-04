"""Que ningun texto tumbe la app por un % sin escapar.

Regresion del crash del 2026-12-03: abrir el detalle de un juego cerraba la
app con MissingFormatArgumentException "Format specifier '% e'".
La causa era `pacing_scale_hint` ("...100% es la resolucion completa."):
`AppLocale.str()` llama a `Resources.getString(id, *args)` y eso formatea
aunque no haya argumentos, asi que el `%` de "100% es" se leyo como el
especificador `% e` (bandera espacio + conversion cientifica) sin argumento.
Lo mismo tenia `pacing_sr_hint` ("...menor al 100%."). La auditoria de
strings solo buscaba `%1$...` y no vio el `%` suelto.

Regla: en un strings.xml, un `%` solo puede aparecer como `%%` (porcentaje
literal) o como especificador valido con argumento (`%1$s`, `%1$d`,
`%2$.2f`, ...). Cualquier otro `%` es un crash en potencia en la pantalla
que use ese texto sin argumentos.

Se corre con python3, sin Android: `python3 tests/test_strings_format.py`
(opcional: una ruta a un res/ o a un strings.xml para comprobar).
"""

import re
import sys
from pathlib import Path

# `%%` literal, y especificadores validos con o sin indice
# (%1$s, %1$d, %2$.2f, %s, %d, ...). Lo que quede con % esta roto.
STRIP = [
    re.compile(r"%%"),
    re.compile(r"%\d+\$(\.\d+)?[sdfeEgG]"),
    re.compile(r"%[sdfeEgG]"),
]

STRING_RE = re.compile(
    r'<string\s+name="([^"]+)"[^>]*>(.*?)</string>', re.DOTALL
)


def check_file(path: Path) -> list[str]:
    text = path.read_text(encoding="utf-8")
    bad = []
    for m in STRING_RE.finditer(text):
        name, value = m.group(1), m.group(2)
        rest = value
        for pat in STRIP:
            rest = pat.sub("", rest)
        if "%" in rest:
            bad.append(f"{path}:{name}: {value.strip()[:160]}")
    return bad


def check_root(root: Path) -> list[str]:
    if root.is_file():
        return check_file(root)
    bad: list[str] = []
    for path in sorted(root.glob("values*/strings.xml")):
        bad += check_file(path)
    return bad


if __name__ == "__main__":
    root = Path(sys.argv[1]) if len(sys.argv) > 1 else (
        Path(__file__).resolve().parent.parent
        / "android/app/src/main/res"
    )
    found = check_root(root)
    if found:
        print("Textos con % sin escapar (tumban la pantalla que los usa):")
        for line in found:
            print("  " + line)
        sys.exit(1)
    print("OK: ningun % sin escapar en los strings.")
