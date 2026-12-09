#!/usr/bin/env python3
"""Genera los iconos comunes para Android (VectorDrawable) y Windows (ResourceDictionary XAML)."""
import json, os
here = os.path.dirname(os.path.abspath(__file__))
icons = {k: v for k, v in json.load(open(os.path.join(here, "icons.json"))).items() if not k.startswith("_")}
adir = os.path.join(here, "..", "android", "app", "src", "main", "res", "drawable")
os.makedirs(adir, exist_ok=True)
for name, d in icons.items():
    paths = []
    if "stroke" in d:
        paths.append(f'    <path android:pathData="{d["stroke"]}" android:strokeColor="#FFFFFFFF" android:strokeWidth="2" '
                     f'android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>')
    if "fill" in d:
        paths.append(f'    <path android:pathData="{d["fill"]}" android:fillColor="#FFFFFFFF"/>')
    xml = ('<?xml version="1.0" encoding="utf-8"?>\n<!-- Generado por branding/gen_icons.py: no editar -->\n'
           '<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp"\n'
           '    android:viewportWidth="24" android:viewportHeight="24">\n' + "\n".join(paths) + "\n</vector>\n")
    open(os.path.join(adir, f"ic_{name}.xml"), "w").write(xml)
wdir = os.path.join(here, "..", "windows", "src", "WiFiShare.Desktop", "Themes")
os.makedirs(wdir, exist_ok=True)
out = ['<!-- Generado por branding/gen_icons.py: no editar -->',
       '<ResourceDictionary xmlns="http://schemas.microsoft.com/winfx/2006/xaml/presentation"',
       '                    xmlns:x="http://schemas.microsoft.com/winfx/2006/xaml">']
for name, d in icons.items():
    if "stroke" in d: out.append(f'    <Geometry x:Key="IconStroke.{name}">{d["stroke"]}</Geometry>')
    if "fill" in d: out.append(f'    <Geometry x:Key="IconFill.{name}">{d["fill"]}</Geometry>')
out.append('</ResourceDictionary>')
open(os.path.join(wdir, "Icons.xaml"), "w").write("\n".join(out) + "\n")
print(f"{len(icons)} iconos generados")
