#![forbid(unsafe_op_in_unsafe_fn)]
//! Spark offline calculator: exact, checked, bounded i128 rational arithmetic.
use std::fmt;
pub const MAX_INPUT_BYTES:usize=4096;
pub const MAX_TOKENS:usize=512;
pub const MAX_DEPTH:usize=64;
pub const MAX_EXPONENT:i128=256;
pub const DECIMAL_PLACES:usize=24;
const MAX_SCI_EXPONENT:i32=128;
#[derive(Clone,Copy,Debug,Eq,PartialEq)]
pub enum ErrorKind {Empty,Syntax,Overflow,DivisionByZero,Domain,Limit,InvalidUtf8,InvalidPointer,Internal}
impl ErrorKind {
 pub const fn code(self)->&'static str {match self{Self::Empty=>"empty_input",Self::Syntax=>"syntax",Self::Overflow=>"overflow",Self::DivisionByZero=>"division_by_zero",Self::Domain=>"domain",Self::Limit=>"limit",Self::InvalidUtf8=>"invalid_utf8",Self::InvalidPointer=>"invalid_pointer",Self::Internal=>"internal"}}
 pub const fn message(self)->&'static str {match self{Self::Empty=>"Enter an arithmetic expression.",Self::Syntax=>"Invalid arithmetic syntax. Use explicit operators and parentheses.",Self::Overflow=>"The exact number exceeds the bounded rational range.",Self::DivisionByZero=>"Division by zero is undefined.",Self::Domain=>"Only integer powers are supported; zero to the power zero is undefined.",Self::Limit=>"The expression exceeds a safety limit.",Self::InvalidUtf8=>"Input must be valid UTF-8.",Self::InvalidPointer=>"Input buffer is missing.",Self::Internal=>"Unexpected calculator error."}}
}
#[derive(Clone,Copy,Debug,Eq,PartialEq)]
pub struct CalcError {pub kind:ErrorKind,pub byte_offset:Option<usize>}
impl CalcError {fn new(kind:ErrorKind)->Self{Self{kind,byte_offset:None}} fn at(mut self,offset:usize)->Self{if self.byte_offset.is_none(){self.byte_offset=Some(offset);}self}}
impl fmt::Display for CalcError{fn fmt(&self,f:&mut fmt::Formatter<'_>)->fmt::Result{write!(f,"{}: {}",self.kind.code(),self.kind.message())?;if let Some(pos)=self.byte_offset{write!(f," (byte {pos})")?;}Ok(())}}
impl std::error::Error for CalcError{}
fn overflow()->CalcError{CalcError::new(ErrorKind::Overflow)}
fn abs_checked(n:i128)->Result<i128,CalcError>{n.checked_abs().ok_or_else(overflow)}
fn gcd(mut a:i128,mut b:i128)->i128{debug_assert!(a>=0&&b>=0);while b!=0{let r=a%b;a=b;b=r;}a}
fn mul(a:i128,b:i128)->Result<i128,CalcError>{a.checked_mul(b).ok_or_else(overflow)}
fn int_pow(mut base:i128,mut exp:u32)->Result<i128,CalcError>{let mut out=1i128;while exp>0{if exp&1==1{out=mul(out,base)?;}exp>>=1;if exp>0{base=mul(base,base)?;}}Ok(out)}
/// Reduced fraction; denominator always positive, symmetric signed i128 range.
/// Exact bounded arithmetic, not arbitrary precision; overflowing intermediates are rejected.
#[derive(Clone,Copy,Debug,Eq,PartialEq)]
pub struct Rational{num:i128,den:i128}
impl Rational{
 pub const ZERO:Self=Self{num:0,den:1};pub const ONE:Self=Self{num:1,den:1};
 pub fn numerator(self)->i128{self.num} pub fn denominator(self)->i128{self.den}
 pub fn new(mut num:i128,mut den:i128)->Result<Self,CalcError>{
  if den==0{return Err(CalcError::new(ErrorKind::DivisionByZero));}if num==0{return Ok(Self::ZERO);}
  abs_checked(num)?;abs_checked(den)?;if den<0{num=num.checked_neg().ok_or_else(overflow)?;den=den.checked_neg().ok_or_else(overflow)?;}
  let g=gcd(abs_checked(num)?,den);Ok(Self{num:num/g,den:den/g})
 }
 pub fn neg(self)->Result<Self,CalcError>{Self::new(self.num.checked_neg().ok_or_else(overflow)?,self.den)}
 pub fn add(self,rhs:Self)->Result<Self,CalcError>{let g=gcd(self.den,rhs.den);let n=mul(self.num,rhs.den/g)?.checked_add(mul(rhs.num,self.den/g)?).ok_or_else(overflow)?;if n==0{return Ok(Self::ZERO);}let reduce=gcd(abs_checked(n)?,g);Self::new(n/reduce,mul(self.den/g,rhs.den/reduce)?)}
 pub fn sub(self,rhs:Self)->Result<Self,CalcError>{self.add(rhs.neg()?)}
 pub fn mul(self,rhs:Self)->Result<Self,CalcError>{if self.num==0||rhs.num==0{return Ok(Self::ZERO);}let a=gcd(abs_checked(self.num)?,rhs.den);let b=gcd(abs_checked(rhs.num)?,self.den);Self::new(mul(self.num/a,rhs.num/b)?,mul(self.den/b,rhs.den/a)?)}
 pub fn div(self,rhs:Self)->Result<Self,CalcError>{if rhs.num==0{return Err(CalcError::new(ErrorKind::DivisionByZero));}self.mul(Self::new(rhs.den,rhs.num)?)}
 pub fn pow(self,exp:Self)->Result<Self,CalcError>{if exp.den!=1{return Err(CalcError::new(ErrorKind::Domain));}if abs_checked(exp.num)?>MAX_EXPONENT{return Err(CalcError::new(ErrorKind::Limit));}if self.num==0&&exp.num==0{return Err(CalcError::new(ErrorKind::Domain));}let mut base=if exp.num<0{Self::ONE.div(self)?}else{self};let mut n=abs_checked(exp.num)?as u32;let mut result=Self::ONE;while n>0{if n&1==1{result=result.mul(base)?;}n>>=1;if n>0{base=base.mul(base)?;}}Ok(result)}
 /// Truncate towards zero to 24 decimal places when necessary; keep exact rational separately.
 pub fn decimal(self)->DecimalDisplay{let num=self.num.unsigned_abs();let den=self.den as u128;let mut rem=num%den;let mut text=if self.num<0{format!("-{}",num/den)}else{(num/den).to_string()};if rem==0{return DecimalDisplay{text,exact:true};}text.push('.');for _ in 0..DECIMAL_PLACES{let mut next=0u128;let mut digit=0u8;for _ in 0..10{next+=rem;if next>=den{next-=den;digit+=1;}}text.push(char::from(b'0'+digit));rem=next;if rem==0{return DecimalDisplay{text,exact:true};}}DecimalDisplay{text,exact:false}}
}
impl fmt::Display for Rational{fn fmt(&self,f:&mut fmt::Formatter<'_>)->fmt::Result{if self.den==1{write!(f,"{}",self.num)}else{write!(f,"{}/{}",self.num,self.den)}}}
#[derive(Debug,Clone,Eq,PartialEq)] pub struct DecimalDisplay{pub text:String,pub exact:bool}
/// Explicit operators; right-associative power, unary sign has lower precedence.
struct Parser<'a>{input:&'a str,pos:usize,tokens:usize}
impl<'a> Parser<'a>{
 fn peek(&self)->Option<char>{self.input[self.pos..].chars().next()}
 fn bump(&mut self)->Option<char>{let c=self.peek()?;self.pos+=c.len_utf8();Some(c)}
 fn spaces(&mut self){while self.peek().is_some_and(char::is_whitespace){self.bump();}}
 fn here(&self,kind:ErrorKind)->CalcError{CalcError::new(kind).at(self.pos)}
 fn tick(&mut self)->Result<(),CalcError>{self.tokens+=1;if self.tokens>MAX_TOKENS{Err(self.here(ErrorKind::Limit))}else{Ok(())}}
 fn depth(&self,depth:usize)->Result<(),CalcError>{if depth>MAX_DEPTH{Err(self.here(ErrorKind::Limit))}else{Ok(())}}
 fn expression(&mut self,depth:usize)->Result<Rational,CalcError>{self.depth(depth)?;let mut lhs=self.term(depth)?;loop{self.spaces();let pos=self.pos;match self.peek(){Some('+')=>{self.tick()?;self.bump();lhs=lhs.add(self.term(depth)?).map_err(|e|e.at(pos))?;}Some('-'|'−')=>{self.tick()?;self.bump();lhs=lhs.sub(self.term(depth)?).map_err(|e|e.at(pos))?;}_=>return Ok(lhs),}}}
 fn term(&mut self,depth:usize)->Result<Rational,CalcError>{let mut lhs=self.unary(depth)?;loop{self.spaces();let pos=self.pos;match self.peek(){Some('*'|'×')=>{self.tick()?;self.bump();lhs=lhs.mul(self.unary(depth)?).map_err(|e|e.at(pos))?;}Some('/'|'÷')=>{self.tick()?;self.bump();lhs=lhs.div(self.unary(depth)?).map_err(|e|e.at(pos))?;}_=>return Ok(lhs),}}}
 fn unary(&mut self,depth:usize)->Result<Rational,CalcError>{self.depth(depth)?;self.spaces();let pos=self.pos;match self.peek(){Some('+')=>{self.tick()?;self.bump();self.unary(depth+1)}Some('-'|'−')=>{self.tick()?;self.bump();self.unary(depth+1)?.neg().map_err(|e|e.at(pos))}_=>self.power(depth),}}
 fn power(&mut self,depth:usize)->Result<Rational,CalcError>{let lhs=self.primary(depth)?;self.spaces();let pos=self.pos;if self.peek()==Some('^'){self.tick()?;self.bump();}else if self.input[self.pos..].starts_with("**"){self.tick()?;self.pos+=2;}else{return Ok(lhs);}lhs.pow(self.unary(depth+1)?).map_err(|e|e.at(pos))}
 fn primary(&mut self,depth:usize)->Result<Rational,CalcError>{self.depth(depth)?;self.spaces();if self.peek()==Some('('){self.tick()?;self.bump();let result=self.expression(depth+1)?;self.spaces();if self.peek()!=Some(')'){return Err(self.here(ErrorKind::Syntax));}self.tick()?;self.bump();Ok(result)}else{self.number()}}
 fn number(&mut self)->Result<Rational,CalcError>{
  let start=self.pos;self.tick()?;let mut digits=Vec::new();while let Some(c)=self.peek().filter(|c|c.is_ascii_digit()){digits.push(c as u8-b'0');self.bump();}let mut scale=0i32;
  if matches!(self.peek(),Some('.'|',')){self.bump();while let Some(c)=self.peek().filter(|c|c.is_ascii_digit()){digits.push(c as u8-b'0');self.bump();scale+=1;}}
  if digits.is_empty(){return Err(self.here(ErrorKind::Syntax));}
  if matches!(self.peek(),Some('e'|'E')){self.bump();let negative=match self.peek(){Some('-'|'−')=>{self.bump();true},Some('+')=>{self.bump();false},_=>false};let mut exp=0i32;let exp_pos=self.pos;while let Some(c)=self.peek().filter(|c|c.is_ascii_digit()){exp=exp.checked_mul(10).and_then(|v|v.checked_add(c as i32 - '0' as i32)).ok_or_else(||self.here(ErrorKind::Limit))?;if exp>MAX_SCI_EXPONENT{return Err(self.here(ErrorKind::Limit));}self.bump();}if exp_pos==self.pos{return Err(self.here(ErrorKind::Syntax));}scale-=if negative{-exp}else{exp};}
  while scale>0&&digits.last()==Some(&0){digits.pop();scale-=1;}let Some(first)=digits.iter().position(|&d|d!=0)else{return Ok(Rational::ZERO);};let mut num=0i128;for &d in &digits[first..]{num=num.checked_mul(10).and_then(|v|v.checked_add(d as i128)).ok_or_else(||overflow().at(start))?;}
  if scale<0{return Rational::new(mul(num,int_pow(10,(-scale)as u32).map_err(|e|e.at(start))?).map_err(|e|e.at(start))?,1).map_err(|e|e.at(start));}
  // Cancel powers of two/five before forming a decimal denominator.
  let mut twos=scale as u32;let mut fives=scale as u32;while twos>0&&num%2==0{num/=2;twos-=1;}while fives>0&&num%5==0{num/=5;fives-=1;}
  let den=mul(int_pow(2,twos).map_err(|e|e.at(start))?,int_pow(5,fives).map_err(|e|e.at(start))?).map_err(|e|e.at(start))?;Rational::new(num,den).map_err(|e|e.at(start))
 }
}
/// Exact bounded arithmetic only; no variables, function calls, implicit multiplication or code evaluation.
pub fn calculate(input:&str)->Result<Rational,CalcError>{if input.len()>MAX_INPUT_BYTES{return Err(CalcError::new(ErrorKind::Limit));}let mut parser=Parser{input,pos:0,tokens:0};parser.spaces();if parser.pos==input.len(){return Err(CalcError::new(ErrorKind::Empty));}let result=parser.expression(0)?;parser.spaces();if parser.pos!=input.len(){return Err(parser.here(ErrorKind::Syntax));}Ok(result)}
fn error_json(error:CalcError)->String{let position=error.byte_offset.map_or_else(||"null".to_owned(),|p|p.to_string());format!("{{\"ok\":false,\"error\":{{\"code\":\"{}\",\"message\":\"{}\",\"byte_offset\":{}}}}}",error.kind.code(),error.kind.message(),position)}
/// Exact numbers encoded as strings, not JSON doubles; no untrusted expression echoed.
pub fn calculate_json(input:&str)->String{match calculate(input){Ok(value)=>{let decimal=value.decimal();format!("{{\"ok\":true,\"numerator\":\"{}\",\"denominator\":\"{}\",\"decimal\":\"{}\",\"decimal_exact\":{},\"arithmetic\":\"bounded_exact_rational\"}}",value.num,value.den,decimal.text,decimal.exact)}Err(error)=>error_json(error)}}
/// C ABI: required UTF-8 bytes, without NUL. NULL or insufficient output => no writes.
/// # Safety
/// Caller supplies readable input_len bytes (bounded to 4096) and writable output capacity;
/// must not modify concurrently. Raw foreign pointers cannot be verified by Rust.
#[no_mangle]
pub unsafe extern "C" fn spark_calc_json_utf8(input:*const u8,input_len:usize,output:*mut u8,capacity:usize)->usize{
 let json=std::panic::catch_unwind(||{if input_len>MAX_INPUT_BYTES{return error_json(CalcError::new(ErrorKind::Limit));}if input_len==0{return calculate_json("");}if input.is_null(){return error_json(CalcError::new(ErrorKind::InvalidPointer));}
  // SAFETY: documented foreign buffer contract and bounded length.
  let bytes=unsafe{std::slice::from_raw_parts(input,input_len)};match std::str::from_utf8(bytes){Ok(expr)=>calculate_json(expr),Err(_)=>error_json(CalcError::new(ErrorKind::InvalidUtf8))}
 }).unwrap_or_else(|_|error_json(CalcError::new(ErrorKind::Internal)));
 let n=json.len();if !output.is_null()&&capacity>=n{unsafe{std::ptr::copy_nonoverlapping(json.as_ptr(),output,n)};}n
}
