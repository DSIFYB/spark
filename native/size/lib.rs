#![no_std]
use core::{ffi::c_void, mem::MaybeUninit};
#[panic_handler]
fn panic(_: &core::panic::PanicInfo) -> ! { loop { core::hint::spin_loop() } }

type Env = *const *const *const c_void;
type Obj = *mut c_void;
type Length = unsafe extern "system" fn(Env, Obj) -> i32;
type Region = unsafe extern "system" fn(Env, Obj, i32, i32, *mut u16);
type Pending = unsafe extern "system" fn(Env) -> u8;

// JNI 1.6 table slots from jni.h. Only called for non-null JVM Strings.
// Keep unpaired surrogate replacement identical to String.getBytes(UTF_8).
#[no_mangle]
pub unsafe extern "system" fn Java_dev_lumen_chat_Utf8Size_countNative(
    env: Env, _: Obj, text: Obj
) -> i64 {
    let length: Length = core::mem::transmute(*(*env).add(164));
    let region: Region = core::mem::transmute(*(*env).add(220));
    let pending: Pending = core::mem::transmute(*(*env).add(228));
    let len = length(env, text);
    let mut block = MaybeUninit::<[u16; 1024]>::uninit();
    let ptr = block.as_mut_ptr().cast::<u16>();
    let (mut bytes, mut offset, mut high) = (0i64, 0, false);
    while offset < len {
        let n = (len-offset).min(1024);
        region(env, text, offset, n, ptr);
        if pending(env) != 0 {return -1;}
        // GetStringRegion initialised precisely n UTF-16 units.
        for &c in core::slice::from_raw_parts(ptr,n as usize) {
            bytes += match c {
                0..=127 => 1,
                128..=2047 => 2,
                0xdc00..=0xdfff if high => 3,
                0xd800..=0xdfff => 1,
                _ => 3,
            };
            high = (0xd800..=0xdbff).contains(&c);
        }
        offset += n;
    }
    bytes
}
