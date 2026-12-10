"use client";
import { Refine } from "@refinedev/core";
export function OwnerRefine({children}:{children:React.ReactNode}){return <Refine options={{syncWithLocation:false,warnWhenUnsavedChanges:true}}>{children}</Refine>}
