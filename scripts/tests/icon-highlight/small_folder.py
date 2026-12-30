# SPDX-License-Identifier: Apache-2.0
"""Compare the production resolver with OEM symbols and execute the linked bridge."""
import ctypes as C
import itertools
import struct


class Profile(C.Structure):
    _fields_ = [("build", C.c_size_t), ("background", C.c_size_t),
                ("default_load", C.c_uint32), ("folder_field", C.c_uint32)]


def check_folder(resolve, image, range_type, path, payload):
    ranges = (range_type * len(image.ranges))(*(range_type(*r) for r in image.ranges))
    data = (C.c_uint8 * len(image.mapped)).from_buffer(image.mapped)
    profile = Profile()

    def matches():
        return resolve(data, len(data), ranges, len(ranges), C.byref(profile))

    admitted = matches()
    # This is the fixture oracle, independent of the production resolver.
    short = path.parent.name in {
        "poco-0330", "poco-0338", "poco-0339", "poco-0343", "poco-0344", "poco-0346", "poco-1383",
    }
    assert admitted == (short or path.parent.name in {
        "9209", "9226", "9239", "9248", "9258", "9259", "9261", "9263", "0308", "0311", "0330", "0338", "0339", "0343", "1029", "1032", "1036", "1383", "0344", "1052", "1675",
    }), path
    if not admitted:
        return {"admitted": False}
    build = image.syms["FolderBackgroundWidget.build"][0][0] + 128
    bg_entry = image.syms["FolderBackgroundWidget._build1x1Background"][0][0]
    background = bg_entry + 112
    assert profile.build == build
    assert profile.background == (0 if short else background)
    mutations = {build: 0xd503201f, background: 0xd503201f}
    if short:
        resource = image.syms["FolderBackgroundWidget._getResourceName"][0][0]
        mutations[resource + 76] = 0xd503201f
        mutations[resource + 120] = profile.default_load
        if path.parent.name == "poco-1383":
            assert profile.folder_field == 0x107 and profile.default_load == 0xb84f3001
            poco = image.syms["FolderBackgroundWidget.isPocoDefaultTheme"][0][0]
            scale = image.syms["FolderBackgroundWidget.scalePocoTheme1x1Layer"][0][0]
            theme = image.syms["FolderBackgroundWidget._buildThemeBackgroundWidget"][0][0]
            getter = image.syms["DeviceConfig.isUseDefaultFolderIcon"][0][0]
            for site in (resource, resource + 72, poco + 84, scale + 36, scale + 48, theme + 76,
                         bg_entry + 204, bg_entry + 288, bg_entry + 296):
                mutations[site] = 0xd503201f
            mutations[getter + 28] = 0xd2800011  # zero policy field must reject
            mutations[resource + 76] = 0xd2800011 | (((profile.default_load >> 12) & 0x1ff) << 5)
            mutations[bg_entry + 252] = profile.default_load
            mutations[resource + 256] = profile.default_load
            # Positive field relocation proof: shifting policy field updates profile dynamically.
            saved_field = image.mapped[getter + 28:getter + 32]
            struct.pack_into("<I", image.mapped, getter + 28, 0xd2800011 | (0x10b << 5))
            try:
                assert matches() and profile.folder_field == 0x10b
            finally:
                image.mapped[getter + 28:getter + 32] = saved_field
            assert matches() and profile.folder_field == 0x107
    for site, replacement in mutations.items():
        saved = image.mapped[site:site + 4]
        struct.pack_into("<I", image.mapped, site, replacement)
        try:
            assert not matches() and not any(bytes(profile)), hex(site)
        finally:
            image.mapped[site:site + 4] = saved
        assert matches()
    if payload:
        execute_bridge(profile, payload)
    return {"admitted": True, "linked_bridge_cases": 12 if payload else 0}


def execute_bridge(profile, payload):
    from payload import symbol_bytes
    from unicorn import Uc, UC_ARCH_ARM64, UC_MODE_ARM
    from unicorn.arm64_const import UC_ARM64_REG_NZCV, UC_ARM64_REG_X0, UC_ARM64_REG_X1

    template, labels = symbol_bytes(payload, "kh_folder_template", "kh_folder_end")
    code, config, slot, flag = 0x10000, 0x20000, 0x30000, 0x30008
    buffer = bytearray(template)
    for label in ("kh_folder_default", "kh_folder_stock"):
        struct.pack_into("<I", buffer, labels[label], profile.default_load)
    struct.pack_into("<I", buffer, labels["kh_folder_field"], 0xd2800001 | profile.folder_field << 5)
    struct.pack_into("<Q", buffer, labels["kh_folder_policy"], slot)
    machine = Uc(UC_ARCH_ARM64, UC_MODE_ARM)
    for address in (code, config, slot):
        machine.mem_map(address, 4096)
    machine.mem_write(code, bytes(buffer))
    stock_field = (profile.default_load >> 12) & 511
    for state, default_icons, default_folder in itertools.product(range(3), (False, True), (False, True)):
        # A null slot covers a partial installation. State 1 is installed but off.
        machine.mem_write(slot, struct.pack("<Q", flag if state else 0))
        machine.mem_write(flag, struct.pack("<I", int(state == 2)))
        machine.mem_write(config + stock_field, struct.pack("<I", 0x20 if default_icons else 0x30))
        machine.mem_write(config + profile.folder_field, struct.pack("<I", 0x20 if default_folder else 0x30))
        machine.reg_write(UC_ARM64_REG_X0, config)
        machine.reg_write(UC_ARM64_REG_NZCV, 0xa0000000)
        machine.emu_start(code, code + labels["kh_folder_resume"], count=20)
        use_material = default_icons or (state == 2 and default_folder)
        assert machine.reg_read(UC_ARM64_REG_X1) == (0x20 if use_material else 0x30)
        assert machine.reg_read(UC_ARM64_REG_X0) == config
        assert machine.reg_read(UC_ARM64_REG_NZCV) == 0xa0000000
