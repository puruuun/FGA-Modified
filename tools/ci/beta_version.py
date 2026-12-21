import configparser
import re
import sys
from pathlib import Path


def beta_version(text):
    properties = configparser.ConfigParser(interpolation=None)
    properties.optionxform = str
    properties.read_string('[version]\n' + text)
    version = properties['version']
    name = version['beta.versionName']
    match = re.fullmatch(r'(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)-beta\.([1-9]\d*)', name, re.ASCII)
    if not match:
        raise ValueError(f'invalid beta.versionName: {name}')
    parts = tuple(map(int, match.groups()))
    code = int(version['beta.versionCode'])
    if code <= 0:
        raise ValueError(f'beta.versionCode must be positive, got {code}')
    return parts, code


def check_beta_version(base, proposed):
    previous, old_code = beta_version(base)
    current, code = beta_version(proposed)
    if current < previous:
        raise ValueError('beta.versionName must not go backwards')
    expected = old_code if current == previous else old_code + 1
    if code != expected:
        raise ValueError(f'beta.versionCode must be {expected}, got {code}')


if __name__ == '__main__':
    try:
        check_beta_version(sys.stdin.read(), Path('version.properties').read_text(encoding='utf-8'))
    except (configparser.Error, KeyError, OSError, ValueError) as error:
        sys.exit(f'Beta version check failed: {error}')
