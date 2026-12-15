#!/usr/bin/env bash
$XGETTEXT $(find src qml -name '*.cpp' -o -name '*.h' -o -name '*.qml') \
  --keyword=i18n:1 --keyword=i18nc:1c,2 --keyword=i18np:1,2 --keyword=i18ncp:1c,2,3 \
  -o "$podir/wingmate-kde.pot"
