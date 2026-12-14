// Prints the proxmark3 wire-protocol facts the app and its PM5/BWM simulator
// rely on, computed by the C compiler from the pinned upstream headers.
// UpstreamContractTest compiles this with the host compiler and compares every
// line against the Kotlin simulator, so a submodule bump that changes the
// protocol fails the tests instead of failing on a real Proxmark5.
//
// Build: cc -I<pm3>/include -I<pm3>/common contract.c <pm3>/common/crc16.c
#include <stdio.h>
#include <string.h>
#include <stddef.h>
#include "pm3_cmd.h"
#include "crc16.h"

static void hex(const char *key, const void *p, size_t n) {
    printf("%s=", key);
    for (size_t i = 0; i < n; i++) printf("%02x", ((const uint8_t *)p)[i]);
    printf("\n");
}

static void crc_vector(const char *key, const uint8_t *d, size_t n) {
    uint8_t first = 0, second = 0;
    compute_crc(CRC_14443_A, d, n, &first, &second);
    // The postamble stores (first << 8) + second as a little-endian uint16.
    printf("%s=%04x\n", key, (unsigned)((first << 8) + second));
}

int main(void) {
    printf("CAPABILITIES_VERSION=%d\n", CAPABILITIES_VERSION);
    printf("sizeof_capabilities=%zu\n", sizeof(capabilities_t));
    printf("sizeof_cmd_preamble=%zu\n", sizeof(PacketCommandNGPreamble));
    printf("sizeof_resp_preamble=%zu\n", sizeof(PacketResponseNGPreamble));
    printf("PM3_CMD_DATA_SIZE=%d\n", PM3_CMD_DATA_SIZE);
    printf("PM3_FPC_MAX_DATA=%d\n", PM3_FPC_MAX_DATA);
    printf("COMMANDNG_PREAMBLE_MAGIC=%08x\n", COMMANDNG_PREAMBLE_MAGIC);
    printf("COMMANDNG_POSTAMBLE_MAGIC=%04x\n", COMMANDNG_POSTAMBLE_MAGIC);
    printf("RESPONSENG_PREAMBLE_MAGIC=%08x\n", RESPONSENG_PREAMBLE_MAGIC);
    printf("RESPONSENG_POSTAMBLE_MAGIC=%04x\n", RESPONSENG_POSTAMBLE_MAGIC);

    printf("CMD_PING=%04x\n", CMD_PING);
    printf("CMD_CAPABILITIES=%04x\n", CMD_CAPABILITIES);
    printf("CMD_VERSION=%04x\n", CMD_VERSION);
    printf("CMD_DEBUG_PRINT_STRING=%04x\n", CMD_DEBUG_PRINT_STRING);
    printf("CMD_PM5_BWM_BLE_NAME=%04x\n", CMD_PM5_BWM_BLE_NAME);
    printf("CMD_PM5_BWM_POWERSAVE=%04x\n", CMD_PM5_BWM_POWERSAVE);
    printf("CMD_PM5_BWM_GET_BATTERY=%04x\n", CMD_PM5_BWM_GET_BATTERY);
    printf("BWM_BLE_NAME_ACTION_GET=%d\n", BWM_BLE_NAME_ACTION_GET);
    printf("BWM_POWERSAVE_ACTION_GET=%d\n", BWM_POWERSAVE_ACTION_GET);
    printf("BWM_BLE_NAME_MAX_LEN=%d\n", BWM_BLE_NAME_MAX_LEN);
    printf("PM3_SUCCESS=%d\n", PM3_SUCCESS);
    printf("PM3_ENOTIMPL=%d\n", PM3_ENOTIMPL);
    printf("CMD_PM5_BWM_BLE=%04x\n", CMD_PM5_BWM_BLE);
    printf("BWM_BLE_ACTION_STATUS=%d\n", BWM_BLE_ACTION_STATUS);
    printf("BWM_BLE_ACTION_ENABLE=%d\n", BWM_BLE_ACTION_ENABLE);
    printf("BWM_BLE_ACTION_PAIRING=%d\n", BWM_BLE_ACTION_PAIRING);
    printf("BWM_BLE_ACTION_KEY=%d\n", BWM_BLE_ACTION_KEY);
    printf("BWM_BLE_ACTION_FORGET=%d\n", BWM_BLE_ACTION_FORGET);
    printf("BWM_BLE_BONDED_MAX=%d\n", BWM_BLE_BONDED_MAX);
    printf("sizeof_bwm_ble_status=%zu\n", sizeof(bwm_ble_status_t));

    // A BWM BLE status reply (pairing on, one bonded phone): the simulator's
    // encoding must match byte for byte.
    bwm_ble_status_t st;
    memset(&st, 0, sizeof(st));
    st.enabled = 1;
    st.state = 2;
    st.bonding = 1;
    memcpy(st.passkey, "482913", 6);
    st.txp_adv = 9;
    st.txp_conn = 9;
    const uint8_t addr[6] = {0xAA, 0xBB, 0xCC, 0x00, 0x11, 0x22};
    memcpy(st.addr, addr, 6);
    strncpy(st.name, "Proxmark5", sizeof(st.name));
    st.bonded_count = 1;
    const uint8_t peer[7] = {0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x01};
    memcpy(st.bonded[0], peer, 7);
    hex("bwm_ble_status_sample", &st, sizeof(st));

    // The capabilities a Proxmark5 with the BWM fitted reports over the BWM
    // (FPC) link: what the simulator must send byte for byte.
    capabilities_t c;
    memset(&c, 0, sizeof(c));
    c.version = CAPABILITIES_VERSION;
    c.baudrate = 115200;
    c.bigbuf_size = 0x10000;
    c.via_fpc = true;
    c.compiled_with_fpc_usart = true;
    c.compiled_with_lf = true;
    c.compiled_with_hitag = true;
    c.compiled_with_em4x50 = true;
    c.compiled_with_em4x70 = true;
    c.compiled_with_hfsniff = true;
    c.compiled_with_iso14443a = true;
    c.compiled_with_iso14443b = true;
    c.compiled_with_iso15693 = true;
    c.compiled_with_felica = true;
    c.compiled_with_legicrf = true;
    c.compiled_with_iclass = true;
    c.compiled_with_seos = true;
    c.hw_available_fpga_flash = true;
    c.hw_available_i2c_eeprom = true;
    c.is_pm5 = true;
    c.is_pm5_std_ant = true;
    c.max_cmd_data_size = PM3_FPC_MAX_DATA;
    c.em_size = 4096;
    c.compiled_with_bwm = true;
    c.compiled_with_cep = true;
    hex("pm5_bwm_capabilities", &c, sizeof(c));

    const uint8_t v1[] = {0x00, 0x00};
    const uint8_t v2[] = {0x12, 0x34};
    const uint8_t v3[] = {'P', 'M', '3', 'a', 0x00, 0x80, 0x09, 0x01};
    crc_vector("crc_a_0000", v1, sizeof(v1));
    crc_vector("crc_a_1234", v2, sizeof(v2));
    crc_vector("crc_a_ping_preamble", v3, sizeof(v3));
    return 0;
}
