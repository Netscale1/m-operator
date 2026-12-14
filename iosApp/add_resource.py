"""Adds files (paths relative to iosApp/iosApp) to the iosApp target's Copy Bundle Resources."""
import hashlib, re, sys
p = 'iosApp/iosApp.xcodeproj/project.pbxproj'
s = open(p).read()
def i(name): return hashlib.md5(name.encode()).hexdigest()[:24].upper()
app_group = re.search(r'(\w{24}) /\* iosApp \*/ = \{\n\t\t\tisa = PBXGroup;', s).group(1)
for path in sys.argv[1:]:
    name = path.split('/')[-1]
    ref, build = i('ref.ios.' + path), i('build.ios.' + path)
    if ref in s: continue
    kind = 'file' if not name.endswith('.txt') else 'text'
    s = s.replace('/* End PBXBuildFile section */', f'\t\t{build} /* {name} in Resources */ = {{isa = PBXBuildFile; fileRef = {ref} /* {name} */; }};\n/* End PBXBuildFile section */')
    s = s.replace('/* End PBXFileReference section */', f'\t\t{ref} /* {name} */ = {{isa = PBXFileReference; lastKnownFileType = {kind}; path = "{path}"; sourceTree = "<group>"; }};\n/* End PBXFileReference section */')
    s = re.sub(r'(%s /\* iosApp \*/ = \{\n\t\t\tisa = PBXGroup;\n\t\t\tchildren = \(\n)' % app_group, r'\g<1>' + f'\t\t\t\t{ref} /* {name} */,\n', s)
    s = re.sub(r'(/\* Resources \*/ = \{\n\t\t\tisa = PBXResourcesBuildPhase;\n\t\t\tbuildActionMask = 2147483647;\n\t\t\tfiles = \(\n)', r'\g<1>' + f'\t\t\t\t{build} /* {name} in Resources */,\n', s)
open(p, 'w').write(s)
