"""Files from other projects that the tests need. Pinned by checksum."""
import hashlib, shutil, urllib.parse, urllib.request
import stack

FILES = {
    "velocity": ("https://fill-data.papermc.io/v1/objects/b42e65870c967e066c4ec464fcebfa115658facb676e0cce6077116b094e0b78/"
                 "velocity-4.4.1-1.jar", "sha256", "b42e65870c967e066c4ec464fcebfa115658facb676e0cce6077116b094e0b78"),
    "proxy-compatible-forge": ("https://cdn.modrinth.com/data/vDyrHl8l/versions/qiZ49HIW/proxy-compatible-forge-1.3.1.jar",
        "sha512", "dba5b70fedcb0f5fdc014801ab43e6d048f24b531de8aea5b70ea223760b66ae9fba3033c2ccd9d78793b9ea2f9d3b47ae1f4caa95aa129d989f97e63636b4ab"),
    "powah": ("https://cdn.modrinth.com/data/KZO4S4DO/versions/1prWLuga/Powah-6.2.10.jar",
        "sha512", "41d616d3d944faaee2cde4d15b3fc35cdd154690169f43d8436e6432df50db90355ca5fef78bd0f7864d97d9a14039280c8fb78d8c3e1d407618c7ccff47d97f"),
    "better-compatibility-checker": ("https://cdn.modrinth.com/data/KJhXPbHQ/versions/NYkU1ldY/better-compatability-checker-neoforge-21.1.8.jar",
        "sha512", "43f8817abd4c48f2cf2087332a84e9840bde232bc62f838badb241f31bbabaa68ebb0b6403875ea66338cf76c0e394f13fafdee3804a37462c04f0acc7dfcd81"),
    "cloth-config": ("https://cdn.modrinth.com/data/9s6osm5g/versions/izKINKFg/cloth-config-15.0.140-neoforge.jar",
        "sha512", "aaf9b010955b8cd294e5a92f069985b18729fd5e2cf22d351f1dff9680f15488688803ec41e77e941cbde130ceb535014ca4c868047d80ab69c2d508e216654d"),
    "guideme": ("https://cdn.modrinth.com/data/Ck4E7v7R/versions/QeYKsstN/guideme-21.1.22.jar",
        "sha512", "2a7b29143c1bef18375f221c337c6e744d04b79bc3cc10cadac46b7d6bb217ad78c51a3c33cd802b221cc7b38ff04a3f7064bd63d292e53bf9f3e09047eeda24"),
}


def get(name):
    """The file's path. Downloads it once, and never uses one with another checksum."""
    url, kind, expected = FILES[name]
    path = stack.WORK.parent / "work-downloads" / urllib.parse.unquote(url.rsplit("/", 1)[1])
    if not path.exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        part = path.with_suffix(".part")
        request = urllib.request.Request(url, headers={"User-Agent": "tendrils-ci"})
        with urllib.request.urlopen(request, timeout=120) as response, open(part, "wb") as out:
            shutil.copyfileobj(response, out)
        part.rename(path)
    if hashlib.new(kind, path.read_bytes()).hexdigest() != expected:
        path.unlink()
        raise stack.Failure(f"{name} has the wrong checksum")
    return path
