#version 450
#define GPU
#define real float
#define FEPS 1.0e-5
layout(set=0,binding=0,std430) readonly buffer TB{uint T[];};
layout(set=0,binding=1,std430) buffer WB{uint W[];};
layout(set=0,binding=2,std430) writeonly buffer OB{uint OUTB[];};
layout(push_constant) uniform PC{int base;};
