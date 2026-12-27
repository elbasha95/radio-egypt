import os, re, sys, urllib.request, xml.etree.ElementTree as ET, zipfile, io

CENTRAL = "https://repo1.maven.org/maven2"
GOOGLE = "https://dl.google.com/dl/android/maven2"
LIB = os.path.expanduser("~/workspace/.robo/lib")
os.makedirs(LIB, exist_ok=True)
NS = {"m": "http://maven.apache.org/POM/4.0.0"}

def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "fetch/1"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read()

def path(g, a, v):
    return f"{g.replace('.', '/')}/{a}/{v}/{a}-{v}"

seen = {}
queue = [("org.robolectric", "robolectric", "4.14.1"),
         ("junit", "junit", "4.13.2")]

def resolve_props(text, props):
    for _ in range(5):
        m = re.findall(r"\$\{([^}]+)\}", text or "")
        if not m: break
        for k in m:
            text = text.replace("${" + k + "}", props.get(k, ""))
    return text

while queue:
    g, a, v = queue.pop(0)
    if (g, a) in seen: continue
    seen[(g, a)] = v
    pom = None
    for base in (CENTRAL, GOOGLE):
        try:
            pom = fetch(f"{base}/{path(g,a,v)}.pom"); repo = base; break
        except Exception:
            pass
    if pom is None:
        print("POM FAIL", g, a, v); continue
    root = ET.fromstring(pom)
    props = {}
    # parent props (one level, recursive-ish)
    parent = root.find("m:parent", NS)
    chain = [(root, props)]
    if parent is not None:
        pg = parent.findtext("m:groupId", "", NS); pa = parent.findtext("m:artifactId", "", NS)
        pv = parent.findtext("m:version", "", NS)
        for base in (CENTRAL, GOOGLE):
            try:
                proot = ET.fromstring(fetch(f"{base}/{path(pg,pa,pv)}.pom"))
                pp = {}
                pel = proot.find("m:properties", NS)
                if pel is not None:
                    for ch in pel: pp[ch.tag.split('}')[1]] = ch.text or ""
                props.update(pp)
                # parent dependencyManagement
                dm = proot.find("m:dependencyManagement/m:dependencies", NS)
                if dm is not None:
                    for d in dm.findall("m:dependency", NS):
                        dg = resolve_props(d.findtext("m:groupId","",NS), props)
                        da = resolve_props(d.findtext("m:artifactId","",NS), props)
                        dv = resolve_props(d.findtext("m:version","",NS), props)
                        if dv: props[f"dm:{dg}:{da}"] = dv
                break
            except Exception:
                pass
    pel = root.find("m:properties", NS)
    if pel is not None:
        for ch in pel: props[ch.tag.split('}')[1]] = ch.text or ""
    props["project.version"] = v; props["project.groupId"] = g
    dm = root.find("m:dependencyManagement/m:dependencies", NS)
    if dm is not None:
        for d in dm.findall("m:dependency", NS):
            dg = resolve_props(d.findtext("m:groupId","",NS), props)
            da = resolve_props(d.findtext("m:artifactId","",NS), props)
            dv = resolve_props(d.findtext("m:version","",NS), props)
            if dv: props[f"dm:{dg}:{da}"] = dv
    packaging = root.findtext("m:packaging", "jar", NS)
    # download artifact
    ext = "aar" if packaging == "aar" else "jar"
    dest = os.path.join(LIB, f"{a}-{v}.jar")
    if not os.path.exists(dest):
        data = None
        for base in (CENTRAL, GOOGLE):
            try:
                data = fetch(f"{base}/{path(g,a,v)}.{ext}"); break
            except Exception:
                pass
        if data is None:
            print("JAR FAIL", g, a, v, ext)
        elif ext == "aar":
            z = zipfile.ZipFile(io.BytesIO(data))
            open(dest, "wb").write(z.read("classes.jar"))
            print("aar->jar", a, v)
        else:
            open(dest, "wb").write(data)
            print("jar", a, v, len(data))
    deps = root.find("m:dependencies", NS)
    if deps is not None:
        for d in deps.findall("m:dependency", NS):
            scope = d.findtext("m:scope", "compile", NS)
            if scope in ("test", "provided", "system"): continue
            if d.findtext("m:optional", "false", NS) == "true": continue
            dg = resolve_props(d.findtext("m:groupId","",NS), props)
            da = resolve_props(d.findtext("m:artifactId","",NS), props)
            dv = resolve_props(d.findtext("m:version","",NS), props)
            if not dv or "${" in dv:
                dv = props.get(f"dm:{dg}:{da}", "")
            if not dg or not da or not dv or "${" in dv:
                print("skip dep", dg, da, dv); continue
            if dv.startswith("[") or dv.startswith("("):
                dv = dv.strip("[]()").split(",")[0]
            if (dg, da) not in seen:
                queue.append((dg, da, dv))
print("done", len(seen))
