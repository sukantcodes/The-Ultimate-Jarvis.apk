"use client";
import { Refine } from "@refinedev/core";
import { useRouter } from "next/navigation";
export function OwnerRefine({children}:{children:React.ReactNode}){const router=useRouter();return <Refine options={{syncWithLocation:false,warnWhenUnsavedChanges:true}} routerProvider={{go:({to})=>{router.push(typeof to==="string"?to:String(to));return()=>undefined},back:()=>router.back(),parse:()=>({params:{},pathname:location.pathname}),Link:({to,children,...props}:any)=><a href={typeof to==="string"?to:String(to)} {...props}>{children}</a>}}>{children}</Refine>}
