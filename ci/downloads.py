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
    "curios": ("https://cdn.modrinth.com/data/vvuO3ImH/versions/8lywiRts/curios-neoforge-9.6.1%2B1.21.1.jar",
        "sha512", "da2b98fac6c9c01cddbc37e35392f9ba4ef430b580549297bfbff2f04632d31b63da66f5db281e28bc7828f7a0f31672c0a71008ac8f2f530fe43e78ae0c4bc0"),
    "ae2": ("https://cdn.modrinth.com/data/XxWD5pD3/versions/7Ac6mXbf/appliedenergistics2-19.2.20.jar",
        "sha512", "5caab83d4f4134d0161f22307aaf642c6ba89756490a2170986b236efca9ce2b2aa95a1ba82d483227702369bc3cac7aaa4e45fec885059f8b5da4f0d30205b9"),
    "refined-storage": ("https://cdn.modrinth.com/data/KDvYkUg3/versions/lHHiI26k/refinedstorage-neoforge-2.0.9.jar",
        "sha512", "b98a938b8af859f1952bfb35fb6db712835a7dead88fa15258ac0f4f06b26b08ebfa49fd9a35b2c81f7a745b3cd4370ced98c242d0fe7473ba019d92da8f6c57"),
    "sophisticated-backpacks": ("https://cdn.modrinth.com/data/TyCTlI4b/versions/vhkbiwCN/sophisticatedbackpacks-1.21.1-3.26.27.2292.jar",
        "sha512", "cfeccf7af77b0fa6143d7f6371e22f4eb0901d5b05e774bc59e31ffc2ab2463e392d685ee7d3b857bd546916f51b7a065152b4bb1c7420d8ec1a9935e7cc0afc"),
    "sophisticated-core": ("https://cdn.modrinth.com/data/nmoqTijg/versions/MeaGiakb/sophisticatedcore-1.21.1-1.5.51.2541.jar",
        "sha512", "e12b8815b7f29e917c13556f8a8aad852cbb9512463ae7c2ac5171bce8d41935c76a39d4531a67c8ee12ba469c2b4f219343b2363f166cf24540ef97b20d4d26"),
    "sophisticated-storage": ("https://cdn.modrinth.com/data/hMlaZH8f/versions/PiTVywQl/sophisticatedstorage-1.21.1-1.6.30.2280.jar",
        "sha512", "2e511b3419d09eab30a3e3baee8d70e5bd4971bec8f1da1ed260e6e2a3207f178786417b072c3b537557720a9a263ee2bfcc9ad7df15242ac35b9af7b9bd6e50"),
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
