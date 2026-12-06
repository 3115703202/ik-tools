package com.roomarchive.server.netdisk;

/** 6 个内置网盘平台适配器；协议仍复用 NetDiskResolver，行为不变。 */
final class QuarkResolver extends NetDiskPlatformResolver {
    QuarkResolver() { super("quark", "夸克网盘"); }
}

final class UcResolver extends NetDiskPlatformResolver {
    UcResolver() { super("uc", "UC 网盘"); }
}

final class Pan123Resolver extends NetDiskPlatformResolver {
    Pan123Resolver() { super("pan123", "123 云盘"); }
}

final class FeijipanResolver extends NetDiskPlatformResolver {
    FeijipanResolver() { super("feijipan", "小飞机网盘"); }
}

final class CtfileResolver extends NetDiskPlatformResolver {
    CtfileResolver() { super("ctfile", "城通网盘"); }
}

final class GitHubResolver extends NetDiskPlatformResolver {
    GitHubResolver() { super("github", "GitHub"); }
}
