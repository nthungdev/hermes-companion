"""Verify native Android and Wear OS role tokens stay aligned with design/tokens/hermes.tokens.json."""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_tokens  # noqa: E402

TOKENS_PATH = ROOT / 'design/tokens/hermes.tokens.json'
PHONE_ROLES = ROOT / 'android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesRoles.kt'
PHONE_PALETTE = ROOT / 'android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesPalette.kt'
PHONE_TYPE = ROOT / 'android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesType.kt'
WATCH_ROLES = ROOT / 'android/app/src/main/kotlin/com/hermes/watch/ui/theme/HermesRoles.kt'

# Platform conversion: web preview control.target is 44px; Android and Wear OS enforce 48.dp minimum.
PLATFORM_CONTROL_OVERRIDES = {
    'control.target': 48,
}


def parse_kotlin_colors(path):
    text = path.read_text()
    return {
        name: f'#{hex_value.lower()}'
        for name, hex_value in re.findall(r'\bval\s+(\w+)\s*=\s*Color\(0xFF([0-9A-Fa-f]{6})\)', text)
    }


def extract_constructor_body(text, class_name):
    match = re.search(rf'data class {re.escape(class_name)}\s*\(', text)
    if not match:
        raise ValueError(f'Missing data class {class_name}')
    start = match.end()
    depth = 1
    i = start
    n = len(text)
    while i < n and depth > 0:
        ch = text[i]
        # Line comment: // ... \n
        if ch == '/' and i + 1 < n and text[i + 1] == '/':
            newline = text.find('\n', i + 2)
            i = n if newline == -1 else newline + 1
            continue
        # Nested Kotlin block comment: /* ... /* ... */ ... */
        if ch == '/' and i + 1 < n and text[i + 1] == '*':
            comment_depth = 1
            i += 2
            while i < n and comment_depth > 0:
                if text[i] == '/' and i + 1 < n and text[i + 1] == '*':
                    comment_depth += 1
                    i += 2
                elif text[i] == '*' and i + 1 < n and text[i + 1] == '/':
                    comment_depth -= 1
                    i += 2
                else:
                    i += 1
            if comment_depth != 0:
                raise ValueError(f'Unclosed block comment in data class {class_name}')
            continue
        # Kotlin raw string: """...""" (no backslash escapes; ends at the last 3 quotes of a 3+ run)
        if text.startswith('"""', i):
            i += 3
            closed = False
            while i < n:
                if text.startswith('"""', i):
                    while i < n and text[i] == '"':
                        i += 1
                    closed = True
                    break
                i += 1
            if not closed:
                raise ValueError(f'Unclosed raw string in data class {class_name}')
            continue
        # Regular double-quoted string: "..."
        if ch == '"':
            i += 1
            closed = False
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == '"':
                    i += 1
                    closed = True
                    break
                i += 1
            if not closed:
                raise ValueError(f'Unclosed string literal in data class {class_name}')
            continue
        # Kotlin char literal: '...', including '"' and '\''
        if ch == "'":
            i += 1
            closed = False
            while i < n:
                if text[i] == '\\':
                    i += 2
                    continue
                if text[i] == "'":
                    i += 1
                    closed = True
                    break
                i += 1
            if not closed:
                raise ValueError(f'Unclosed char literal in data class {class_name}')
            continue
        if ch == '(':
            depth += 1
        elif ch == ')':
            depth -= 1
            if depth == 0:
                return text[start:i]
        i += 1
    raise ValueError(f'Unclosed constructor for data class {class_name}')


def parse_data_class_dp(path, class_name):
    body = extract_constructor_body(path.read_text(), class_name)
    return {
        name: int(value)
        for name, value in re.findall(r'\bval\s+(\w+)\s*:\s*Dp\s*=\s*(\d+)\.dp', body)
    }


def parse_data_class_ms(path, class_name):
    body = extract_constructor_body(path.read_text(), class_name)
    return {
        name: int(value)
        for name, value in re.findall(r'\bval\s+(\w+)Ms\s*:\s*Int\s*=\s*(\d+)', body)
    }


def parse_typography_sp(path):
    text = path.read_text()
    sizes = {}
    for role, sp in re.findall(r'\bval\s+(\w+)\s*:\s*TextStyle\s*=.*?fontSize\s*=\s*([\d.]+)\.sp', text, re.S):
        sizes[role] = float(sp)
    all_sp = [float(v) for v in re.findall(r'fontSize\s*=\s*([\d.]+)\.sp', text)]
    return sizes, all_sp


def pascal(token_key):
    group, name = token_key.split('.')
    return group[0].upper() + group[1:] + name[0].upper() + name[1:]


def check_colors(errors, label, json_values, kt_colors, groups):
    for group in groups:
        for key, expected in json_values.items():
            if not key.startswith(f'{group}.'):
                continue
            kt_name = pascal(key)
            actual = kt_colors.get(kt_name)
            if actual != expected:
                errors.append(f'{label}: {key} ({kt_name}) expected {expected}, found {actual}')


def check_dimensions(errors, label, json_values, actual_map, group, overrides=None):
    overrides = overrides or {}
    for key, raw in json_values.items():
        if not key.startswith(f'{group}.'):
            continue
        name = key.split('.')[1]
        expected = overrides.get(key, int(raw[:-2]))
        actual = actual_map.get(name)
        if actual != expected:
            errors.append(f'{label}: {key} expected {expected}, found {actual}')


def check_no_preview_avatar(errors):
    for module_dir in (ROOT / 'android/mobile/src/main', ROOT / 'android/app/src/main'):
        hits = list(module_dir.rglob('*hermes-avatar*')) + list(module_dir.rglob('*hermes_avatar*'))
        for hit in hits:
            errors.append(f'Preview avatar asset must not be packaged: {hit.relative_to(ROOT)}')


def main():
    source = json.loads(TOKENS_PATH.read_text())
    values, _ = build_tokens.compile_tokens(source)
    errors = []

    phone_colors = parse_kotlin_colors(PHONE_ROLES)
    watch_colors = parse_kotlin_colors(WATCH_ROLES)

    check_colors(errors, 'phone', values, phone_colors, ('phone', 'light', 'status', 'dayStatus'))
    check_colors(errors, 'watch', values, watch_colors, ('watch', 'status'))
    phone_palette_colors = parse_kotlin_colors(PHONE_PALETTE)
    if phone_palette_colors.get('Black') != values['palette.black']:
        errors.append(
            f"phone: palette.black (HermesPalette.Black) expected {values['palette.black']}, "
            f"found {phone_palette_colors.get('Black')}"
        )

    check_dimensions(errors, 'phone', values, parse_data_class_dp(PHONE_TYPE, 'HermesSpacing'), 'space')
    check_dimensions(errors, 'phone', values, parse_data_class_dp(PHONE_ROLES, 'HermesRoleRadii'), 'radius')
    check_dimensions(
        errors,
        'phone',
        values,
        parse_data_class_dp(PHONE_ROLES, 'HermesRoleControls'),
        'control',
        PLATFORM_CONTROL_OVERRIDES,
    )
    check_dimensions(errors, 'phone', values, parse_data_class_ms(PHONE_ROLES, 'HermesRoleMotion'), 'motion')

    check_dimensions(errors, 'watch', values, parse_data_class_dp(WATCH_ROLES, 'HermesWatchSpacing'), 'space')
    check_dimensions(errors, 'watch', values, parse_data_class_dp(WATCH_ROLES, 'HermesRoleRadii'), 'radius')
    check_dimensions(
        errors,
        'watch',
        values,
        parse_data_class_dp(WATCH_ROLES, 'HermesRoleControls'),
        'control',
        PLATFORM_CONTROL_OVERRIDES,
    )
    check_dimensions(errors, 'watch', values, parse_data_class_ms(WATCH_ROLES, 'HermesRoleMotion'), 'motion')

    for label, path in (('phone', PHONE_ROLES), ('watch', WATCH_ROLES)):
        sizes, all_sp = parse_typography_sp(path)
        for key, raw in values.items():
            if not key.startswith('size.'):
                continue
            name = key.split('.')[1]
            expected = float(raw[:-2])
            actual = sizes.get(name)
            if actual != expected:
                errors.append(f'{label}: {key} expected {expected}sp, found {actual}')
        below_floor = [v for v in all_sp if v < 12.0]
        if below_floor:
            errors.append(f'{label}: found fontSize below 12.sp floor: {below_floor}')

    check_no_preview_avatar(errors)

    if errors:
        print('Native token drift detected:', file=sys.stderr)
        for err in errors:
            print(f'  - {err}', file=sys.stderr)
        raise SystemExit(1)

    build_tokens.check_contrast(values)
    print('Native phone and watch tokens match hermes.tokens.json with no drift.')


if __name__ == '__main__':
    main()
