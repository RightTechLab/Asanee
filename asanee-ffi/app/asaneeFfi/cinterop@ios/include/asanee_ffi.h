#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>


typedef struct RustBuffer
{
    int64_t capacity;
    int64_t len;
    uint8_t *_Nullable data;
} RustBuffer;

typedef struct ForeignBytes
{
    int32_t len;
    const uint8_t *_Nullable data;
} ForeignBytes;

typedef struct UniffiRustCallStatus {
  int8_t code;
  RustBuffer errorBuf;
} UniffiRustCallStatus;

// Public interface members begin here.


// Contains loading, initialization code,
// and the FFI Function declarations.

typedef void (*UniffiRustFutureContinuationCallback)(int64_t, int8_t
    );

typedef void (*UniffiForeignFutureFree)(int64_t
    );

typedef void (*UniffiCallbackInterfaceFree)(int64_t
    );

typedef struct UniffiForeignFuture {
    int64_t handle;
    UniffiForeignFutureFree free;
} UniffiForeignFuture;

typedef struct UniffiForeignFutureStructU8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU8;

typedef void (*UniffiForeignFutureCompleteU8)(int64_t, UniffiForeignFutureStructU8
    );

typedef struct UniffiForeignFutureStructI8 {
    int8_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI8;

typedef void (*UniffiForeignFutureCompleteI8)(int64_t, UniffiForeignFutureStructI8
    );

typedef struct UniffiForeignFutureStructU16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU16;

typedef void (*UniffiForeignFutureCompleteU16)(int64_t, UniffiForeignFutureStructU16
    );

typedef struct UniffiForeignFutureStructI16 {
    int16_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI16;

typedef void (*UniffiForeignFutureCompleteI16)(int64_t, UniffiForeignFutureStructI16
    );

typedef struct UniffiForeignFutureStructU32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU32;

typedef void (*UniffiForeignFutureCompleteU32)(int64_t, UniffiForeignFutureStructU32
    );

typedef struct UniffiForeignFutureStructI32 {
    int32_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI32;

typedef void (*UniffiForeignFutureCompleteI32)(int64_t, UniffiForeignFutureStructI32
    );

typedef struct UniffiForeignFutureStructU64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructU64;

typedef void (*UniffiForeignFutureCompleteU64)(int64_t, UniffiForeignFutureStructU64
    );

typedef struct UniffiForeignFutureStructI64 {
    int64_t returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructI64;

typedef void (*UniffiForeignFutureCompleteI64)(int64_t, UniffiForeignFutureStructI64
    );

typedef struct UniffiForeignFutureStructF32 {
    float returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF32;

typedef void (*UniffiForeignFutureCompleteF32)(int64_t, UniffiForeignFutureStructF32
    );

typedef struct UniffiForeignFutureStructF64 {
    double returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructF64;

typedef void (*UniffiForeignFutureCompleteF64)(int64_t, UniffiForeignFutureStructF64
    );

typedef struct UniffiForeignFutureStructPointer {
    void * returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructPointer;

typedef void (*UniffiForeignFutureCompletePointer)(int64_t, UniffiForeignFutureStructPointer
    );

typedef struct UniffiForeignFutureStructRustBuffer {
    RustBuffer returnValue;
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructRustBuffer;

typedef void (*UniffiForeignFutureCompleteRustBuffer)(int64_t, UniffiForeignFutureStructRustBuffer
    );

typedef struct UniffiForeignFutureStructVoid {
    UniffiRustCallStatus callStatus;
} UniffiForeignFutureStructVoid;

typedef void (*UniffiForeignFutureCompleteVoid)(int64_t, UniffiForeignFutureStructVoid
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod0)(int64_t, RustBuffer, RustBuffer, void *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod1)(int64_t, RustBuffer, RustBuffer *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef void (*UniffiCallbackInterfaceSecretStoreMethod2)(int64_t, RustBuffer, void *, 
        UniffiRustCallStatus *_Nonnull uniffiCallStatus
    );

typedef struct UniffiVTableCallbackInterfaceSecretStore {
    UniffiCallbackInterfaceSecretStoreMethod0 put;
    UniffiCallbackInterfaceSecretStoreMethod1 get;
    UniffiCallbackInterfaceSecretStoreMethod2 remove;
    UniffiCallbackInterfaceFree uniffiFree;
} UniffiVTableCallbackInterfaceSecretStore;

void * uniffi_asanee_ffi_fn_clone_asanee(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_free_asanee(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void * uniffi_asanee_ffi_fn_constructor_asanee_open(RustBuffer dbPath, void * secrets, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_accounts(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_activate(void * ptr, RustBuffer accountId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_address_qr_text(void * ptr, RustBuffer pocketId, UniffiRustCallStatus *_Nonnull out_status
);
double uniffi_asanee_ffi_fn_method_asanee_btc_thb(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_cancel_login(void * ptr, RustBuffer ticket, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_check_address_name(void * ptr, RustBuffer name, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_check_server(void * ptr, RustBuffer address, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_connect_nwc(void * ptr, RustBuffer link, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_create_pocket(void * ptr, RustBuffer draft, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_delete_pocket(void * ptr, RustBuffer pocketId, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_disconnect(void * ptr, RustBuffer accountId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_finish_import(void * ptr, RustBuffer ticket, RustBuffer walletIds, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_history(void * ptr, RustBuffer filter, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_import_preview(void * ptr, RustBuffer ticket, UniffiRustCallStatus *_Nonnull out_status
);
int8_t uniffi_asanee_ffi_fn_method_asanee_invoice_paid(void * ptr, RustBuffer paymentHash, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_login(void * ptr, RustBuffer server, RustBuffer username, RustBuffer password, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_look_for_income(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_make_invoice(void * ptr, RustBuffer pocketId, int64_t amount, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_move_sats(void * ptr, RustBuffer from, RustBuffer to, int64_t amount, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_note(void * ptr, RustBuffer what, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_pay(void * ptr, RustBuffer ticket, int64_t amount, RustBuffer pocketId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_prefs(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_quote(void * ptr, RustBuffer ticket, int64_t amount, RustBuffer pocketId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_read_payee(void * ptr, RustBuffer text, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_recheck(void * ptr, RustBuffer txId, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_refresh(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_renew_nwc(void * ptr, RustBuffer accountId, RustBuffer link, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_renew_session(void * ptr, RustBuffer accountId, RustBuffer ticket, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_set_prefs(void * ptr, RustBuffer prefs, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_snapshot(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_asanee_submit_code(void * ptr, RustBuffer ticket, RustBuffer code, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_update_pocket(void * ptr, RustBuffer pocketId, RustBuffer draft, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_asanee_use_token(void * ptr, RustBuffer server, RustBuffer token, UniffiRustCallStatus *_Nonnull out_status
);
void * uniffi_asanee_ffi_fn_clone_secretstore(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_free_secretstore(void * ptr, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_init_callback_vtable_secretstore(UniffiVTableCallbackInterfaceSecretStore const * vtable
);
void uniffi_asanee_ffi_fn_method_secretstore_put(void * ptr, RustBuffer key, RustBuffer value, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_method_secretstore_get(void * ptr, RustBuffer key, UniffiRustCallStatus *_Nonnull out_status
);
void uniffi_asanee_ffi_fn_method_secretstore_remove(void * ptr, RustBuffer key, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer uniffi_asanee_ffi_fn_func_loose_id(UniffiRustCallStatus *_Nonnull out_status
    
);
RustBuffer uniffi_asanee_ffi_fn_func_qr(RustBuffer text, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_asanee_ffi_rustbuffer_alloc(int64_t size, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_asanee_ffi_rustbuffer_from_bytes(ForeignBytes bytes, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rustbuffer_free(RustBuffer buf, UniffiRustCallStatus *_Nonnull out_status
);
RustBuffer ffi_asanee_ffi_rustbuffer_reserve(RustBuffer buf, int64_t additional, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_u8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_u8(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_u8(int64_t handle
);
int8_t ffi_asanee_ffi_rust_future_complete_u8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_i8(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_i8(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_i8(int64_t handle
);
int8_t ffi_asanee_ffi_rust_future_complete_i8(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_u16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_u16(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_u16(int64_t handle
);
int16_t ffi_asanee_ffi_rust_future_complete_u16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_i16(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_i16(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_i16(int64_t handle
);
int16_t ffi_asanee_ffi_rust_future_complete_i16(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_u32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_u32(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_u32(int64_t handle
);
int32_t ffi_asanee_ffi_rust_future_complete_u32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_i32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_i32(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_i32(int64_t handle
);
int32_t ffi_asanee_ffi_rust_future_complete_i32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_u64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_u64(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_u64(int64_t handle
);
int64_t ffi_asanee_ffi_rust_future_complete_u64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_i64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_i64(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_i64(int64_t handle
);
int64_t ffi_asanee_ffi_rust_future_complete_i64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_f32(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_f32(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_f32(int64_t handle
);
float ffi_asanee_ffi_rust_future_complete_f32(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_f64(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_f64(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_f64(int64_t handle
);
double ffi_asanee_ffi_rust_future_complete_f64(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_pointer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_pointer(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_pointer(int64_t handle
);
void * ffi_asanee_ffi_rust_future_complete_pointer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_rust_buffer(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_rust_buffer(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_rust_buffer(int64_t handle
);
RustBuffer ffi_asanee_ffi_rust_future_complete_rust_buffer(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
void ffi_asanee_ffi_rust_future_poll_void(int64_t handle, UniffiRustFutureContinuationCallback callback, int64_t callbackData
);
void ffi_asanee_ffi_rust_future_cancel_void(int64_t handle
);
void ffi_asanee_ffi_rust_future_free_void(int64_t handle
);
void ffi_asanee_ffi_rust_future_complete_void(int64_t handle, UniffiRustCallStatus *_Nonnull out_status
);
int16_t uniffi_asanee_ffi_checksum_func_loose_id(void
    
);
int16_t uniffi_asanee_ffi_checksum_func_qr(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_accounts(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_activate(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_address_qr_text(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_btc_thb(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_cancel_login(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_check_address_name(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_check_server(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_connect_nwc(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_create_pocket(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_delete_pocket(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_disconnect(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_finish_import(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_history(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_import_preview(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_invoice_paid(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_login(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_look_for_income(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_make_invoice(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_move_sats(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_note(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_pay(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_prefs(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_quote(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_read_payee(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_recheck(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_refresh(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_renew_nwc(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_renew_session(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_set_prefs(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_snapshot(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_submit_code(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_update_pocket(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_asanee_use_token(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_secretstore_put(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_secretstore_get(void
    
);
int16_t uniffi_asanee_ffi_checksum_method_secretstore_remove(void
    
);
int16_t uniffi_asanee_ffi_checksum_constructor_asanee_open(void
    
);
int32_t ffi_asanee_ffi_uniffi_contract_version(void
    
);